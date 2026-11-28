package io.github.itskorvael.geoeconomy.fare;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Money;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Fares for other plugins (AutomatedTrains uses this through reflection, so every public method takes and returns only Bukkit and
 * JDK types). A fare is a list of prices, one per currency the owner accepts, stored as {@code "<minor units> <currency id>"}. A rider
 * pays with a banknote in the main hand: the note must be in one of the listed currencies and worth at least that price; the price
 * goes to the recipient and the change comes back as a new note. Wallet money never pays a fare.
 */
public final class FareService {

    /** The most prices one fare may list. */
    public static final int MAX_PRICES = 4;

    private final GeoEconomyPlugin plugin;

    public FareService(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Turns what a player typed ({@code 5 GLD 10 SLV}; a currency name may have several words) into stored prices.
     * Returns null on success with {@code out} filled in, or the reason it was refused.
     */
    public String parsePrices(List<String> words, List<String> out) {
        return parse(words, out, name -> plugin.ledger().resolve(name));
    }

    /** The parsing itself, with the currency lookup passed in so it can be tested on its own. */
    static String parse(List<String> words, List<String> out, Function<String, Optional<String>> resolve) {
        out.clear();
        List<String> entries = new ArrayList<>();
        Long amount = null;
        StringBuilder name = new StringBuilder();
        for (int i = 0; i <= words.size(); i++) {
            Double number = i < words.size() ? number(words.get(i)) : null;
            if (i < words.size() && number == null) { // part of a currency name
                if (amount == null) {
                    return "Write each price as an amount and a currency, like 5 GLD or 5 GLD 10 SLV.";
                }
                name.append(name.length() == 0 ? "" : " ").append(words.get(i));
                continue;
            }
            if (amount != null) { // a number (or the end) closes the price before it
                if (name.length() == 0) {
                    return "Every amount needs a currency after it: 5 GLD 10 SLV.";
                }
                String id = resolve.apply(name.toString()).orElse(null);
                if (id == null) {
                    return "There is no currency called " + name + ".";
                }
                if (amount <= 0) {
                    return "A price has to be more than zero.";
                }
                for (String taken : entries) {
                    if (taken.endsWith(" " + id)) {
                        return "List each currency only once.";
                    }
                }
                entries.add(amount + " " + id);
                name.setLength(0);
            }
            if (number != null) {
                if (!Money.isUsable(number)) {
                    return "That amount is too large.";
                }
                amount = Money.toMinorDown(number);
            }
        }
        if (entries.isEmpty()) {
            return "Write the price as an amount and a currency, like 5 GLD.";
        }
        if (entries.size() > MAX_PRICES) {
            return "A fare can list at most " + MAX_PRICES + " currencies.";
        }
        out.addAll(entries);
        return null;
    }

    private static Double number(String word) {
        try {
            double value = Double.parseDouble(word.replace(',', '.'));
            return Double.isNaN(value) || Double.isInfinite(value) ? null : value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The prices as a player reads them: {@code 5.00 GLD or 10.00 SLV}. Prices in a removed currency are left out. */
    public String describe(List<String> prices) {
        List<String> shown = new ArrayList<>();
        for (String price : prices) {
            String[] parts = price.split(" ", 2);
            if (parts.length == 2 && plugin.ledger().knows(parts[1])) {
                shown.add(plugin.format(parts[1], Long.parseLong(parts[0])));
            }
        }
        return String.join(" or ", shown);
    }

    /**
     * Charges the rider's banknote. Returns {@code OK} (the note is used up, the change is in their inventory and both sides have been
     * told), or why not: {@code NO_NOTE}, {@code NOT_ACCEPTED} (a note in another currency), {@code TOO_LITTLE}, {@code BOND}
     * (a savings bond is no fare), {@code WORTHLESS}, or {@code UNAVAILABLE} when nothing in the fare can be paid any more
     * (paper cash is off, or its currencies were removed) and the ride should be free.
     */
    public String pay(Player rider, UUID recipient, List<String> prices) {
        CashService cash = plugin.cash();
        if (!plugin.settings().cash().enabled() || describe(prices).isEmpty()) {
            return "UNAVAILABLE";
        }
        ItemStack held = rider.getInventory().getItemInMainHand();
        String serial = cash.serial(held);
        if (serial == null) {
            return "NO_NOTE";
        }
        CashService.Entry entry = cash.peek(serial);
        if (entry == null) {
            return "WORTHLESS";
        }
        if (entry.maturesAt() > 0) {
            return "BOND";
        }
        long price = -1;
        for (String text : prices) {
            String[] parts = text.split(" ", 2);
            if (parts.length == 2 && parts[1].equals(entry.currency())) {
                price = Long.parseLong(parts[0]);
            }
        }
        if (price < 0) {
            return "NOT_ACCEPTED";
        }
        CashService.Withdrawal result = cash.payFare(recipient, serial, entry.currency(), price);
        switch (result.result()) {
            case OK -> {
                held.setAmount(held.getAmount() - 1);
                rider.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
                if (result.note() != null) {
                    for (ItemStack left : rider.getInventory().addItem(cash.item(result.note(), rider.getName())).values()) {
                        rider.getWorld().dropItemNaturally(rider.getLocation(), left);
                    }
                }
                Messages messages = plugin.messages();
                String shown = plugin.format(entry.currency(), price);
                messages.send(rider, "fare.paid", Messages.p("amount", shown));
                Player owner = Bukkit.getPlayer(recipient);
                if (owner != null) {
                    messages.send(owner, "fare.received", Messages.p("player", rider.getName()), Messages.p("amount", shown));
                }
                return "OK";
            }
            case TOO_LITTLE -> {
                return "TOO_LITTLE";
            }
            case IS_A_BOND -> {
                return "BOND";
            }
            default -> {
                return "WORTHLESS";
            }
        }
    }
}
