package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.atm.AtmService;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pick the currency to exchange one banknote into. Each currency shows what the new banknote would be worth right now (after the ATM's fee);
 * clicking one does it: the old note is used up and the new one lands in your inventory.
 */
public final class AtmNoteTargetMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final Atm atm;
    private final String serial;
    private final Runnable back;
    private final int page;
    /** How much of the note to exchange, or 0 for all of it. */
    private final long part;

    public AtmNoteTargetMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, String serial, Runnable back) {
        this(plugin, viewer, atm, serial, back, 0, 0);
    }

    private AtmNoteTargetMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, String serial, Runnable back, int page, long part) {
        super(plugin, viewer, 6, plugin.messages().get("menu.atm-note-target-title"));
        this.atm = atm;
        this.serial = serial;
        this.back = back;
        this.page = page;
        this.part = part;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        CashService.Entry entry = plugin.cash().peek(serial);
        if (entry == null || plugin.atms().current(atm) == null) {
            dismiss();
            return;
        }
        List<Currency> targets = new ArrayList<>(plugin.ledger().currencies().stream()
                .filter(c -> !c.id().equals(entry.currency()) && connected(entry.currency(), c.id()))
                .sorted(Comparator.comparing(Currency::name)).toList());
        int start = page * PER_PAGE;
        if (targets.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.atm-note-no-target-name"), messages.getList("menu.atm-note-no-target-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < targets.size(); i++) {
            Currency target = targets.get(start + i);
            AtmService.NoteExchange quote = plugin.atms().quoteNote(atm, viewer.getUniqueId(), serial, target.id(), part);
            Component name = messages.get("menu.wallet-item-name", Messages.p("name", target.name()), Messages.p("symbol", target.symbol()));
            List<Component> lore = new ArrayList<>();
            boolean ok = quote.result() == AtmService.ExchangeResult.OK;
            if (ok) {
                lore.addAll(messages.getList("menu.atm-note-target-lore", Messages.p("out", plugin.format(target.id(), quote.out() - quote.fee())),
                        Messages.p("fee", plugin.format(target.id(), quote.fee()))));
            } else {
                lore.add(refusal(quote.result(), entry, target));
            }
            set(i, Icons.item(ok ? Icons.forCurrency(plugin, target.id()) : Material.GRAY_STAINED_GLASS_PANE, name, lore), click -> exchange(target.id()));
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new AtmNoteTargetMenu(plugin, viewer, atm, serial, back, page - 1, part).open());
        }
        if (part > 0 && part < entry.amount()) {
            set(47, Icons.item(Material.PAPER, messages.get("menu.atm-note-whole-name", Messages.p("part", plugin.format(entry.currency(), part))),
                    messages.getList("menu.atm-note-whole-lore", Messages.p("rest", plugin.format(entry.currency(), entry.amount() - part)))),
                    click -> new AtmNoteTargetMenu(plugin, viewer, atm, serial, back, 0, 0).open());
        } else {
            set(47, Icons.item(Material.NAME_TAG, messages.get("menu.atm-note-part-name"), messages.getList("menu.atm-note-part-lore")),
                    click -> askPart(entry));
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if (start + PER_PAGE < targets.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new AtmNoteTargetMenu(plugin, viewer, atm, serial, back, page + 1, part).open());
        }
    }

    /** Closes the screen and asks how much of the note to exchange; the same screen then shows what each currency would give for that much. */
    private void askPart(CashService.Entry entry) {
        Messages messages = plugin.messages();
        messages.send(viewer, "atm.type-prompt-note", Messages.p("note", plugin.format(entry.currency(), entry.amount())),
                Messages.p("max", plugin.format(entry.currency(), entry.amount())));
        plugin.prompts().ask(viewer, text -> {
            long amount = Prompts.amount(text, entry.amount());
            if (amount <= 0 || amount > entry.amount()) {
                messages.send(viewer, "generic.bad-amount");
                new AtmNoteTargetMenu(plugin, viewer, atm, serial, back, 0, part).open();
                return;
            }
            new AtmNoteTargetMenu(plugin, viewer, atm, serial, back, 0, amount >= entry.amount() ? 0 : amount).open();
        }, () -> new AtmNoteTargetMenu(plugin, viewer, atm, serial, back, 0, part).open());
    }

    /** True if a pool links the two currencies, directly or through one other currency. */
    private boolean connected(String from, String to) {
        var probe = plugin.ledger().quote(from, to, 1).result();
        return probe != Ledger.SwapResult.NO_ROUTE && probe != Ledger.SwapResult.SAME_CURRENCY && probe != Ledger.SwapResult.UNKNOWN_CURRENCY
                && probe != Ledger.SwapResult.INVALID;
    }

    private Component refusal(AtmService.ExchangeResult result, CashService.Entry entry, Currency target) {
        Messages messages = plugin.messages();
        return switch (result) {
            case HALTED -> messages.get("menu.halted", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(
                    Math.max(60_000, plugin.ledger().haltLeft(entry.currency(), target.id())))));
            case TOO_BIG -> messages.get("menu.too-big", Messages.p("max", plugin.format(entry.currency(), plugin.ledger().maxTrade(entry.currency(), target.id()))));
            case NOTE_TOO_SMALL -> messages.get("menu.atm-note-too-small");
            case NOTE_TOO_BIG -> messages.get("menu.atm-note-too-big");
            case REST_TOO_SMALL -> messages.get("menu.atm-note-rest-small");
            default -> messages.get("menu.too-small");
        };
    }

    private void exchange(String to) {
        Messages messages = plugin.messages();
        String from = null;
        CashService.Entry entry = plugin.cash().peek(serial);
        if (entry != null) {
            from = entry.currency();
        }
        // The note must still be in the player's inventory.
        ItemStack[] contents = viewer.getInventory().getStorageContents();
        int slot = -1;
        for (int i = 0; i < contents.length; i++) {
            if (serial.equals(plugin.cash().serial(contents[i]))) {
                slot = i;
                break;
            }
        }
        if (slot < 0 || from == null) {
            messages.send(viewer, "cash.worthless");
            back.run();
            return;
        }
        AtmService.NoteExchange result = plugin.atms().exchangeNote(atm, viewer.getUniqueId(), serial, to, part);
        switch (result.result()) {
            case OK -> {
                ItemStack old = contents[slot];
                old.setAmount(old.getAmount() - 1);
                viewer.getInventory().setItem(slot, old.getAmount() <= 0 ? null : old);
                give(result.note());
                give(result.rest());
                var in = Messages.p("in", plugin.format(from, result.in()));
                var out = Messages.p("out", plugin.format(to, result.out() - result.fee()));
                if (result.routed()) {
                    messages.send(viewer, "atm.exchanged-via", in, out, Messages.p("via", result.via()));
                } else {
                    messages.send(viewer, "atm.exchanged", in, out);
                }
                if (result.rest() != null) {
                    messages.send(viewer, "atm.exchange-rest", Messages.p("rest", plugin.format(from, result.rest().amount())));
                }
                if (result.fee() > 0) {
                    messages.send(viewer, "atm.fee-paid", Messages.p("fee", plugin.format(to, result.fee())), Messages.p("owner", GeoEconomyPlugin.playerName(atm.owner())));
                }
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
                back.run();
                return;
            }
            case UNDONE -> {
                // The note was cashed and the exchange then failed: the money went back into a note, so swap the item for it.
                ItemStack old = contents[slot];
                old.setAmount(old.getAmount() - 1);
                viewer.getInventory().setItem(slot, old.getAmount() <= 0 ? null : old);
                give(result.note());
                messages.send(viewer, "atm.exchange-undone");
            }
            case KEPT_IN_WALLET -> {
                ItemStack old = contents[slot];
                old.setAmount(old.getAmount() - 1);
                viewer.getInventory().setItem(slot, old.getAmount() <= 0 ? null : old);
                messages.send(viewer, "atm.exchange-kept", Messages.p("out", plugin.format(to, result.out())));
            }
            case WORTHLESS -> messages.send(viewer, "cash.worthless");
            case IS_A_BOND -> messages.send(viewer, "atm.exchange-bond");
            case NO_ROUTE -> messages.send(viewer, "exchange.no-route");
            case SAME -> messages.send(viewer, "exchange.same");
            case TOO_SMALL -> messages.send(viewer, "exchange.too-small");
            case HALTED -> messages.send(viewer, "exchange.halted", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(
                    Math.max(60_000, plugin.ledger().haltLeft(from, to)))));
            case TOO_BIG -> messages.send(viewer, "exchange.too-big",
                    Messages.p("limit", String.format(java.util.Locale.ROOT, "%.0f%%", plugin.settings().safety().maxImpactPercent())),
                    Messages.p("max", plugin.format(from, plugin.ledger().maxTrade(from, to))));
            case NOTE_TOO_SMALL -> messages.send(viewer, "cash.too-small", Messages.p("min", plugin.format(to, plugin.settings().cash().minAmount())));
            case NOTE_TOO_BIG -> messages.send(viewer, "cash.too-big", Messages.p("max", plugin.format(to, plugin.settings().cash().maxAmount())));
            case REST_TOO_SMALL -> messages.send(viewer, "atm.exchange-rest-small", Messages.p("min", plugin.format(from, plugin.settings().cash().minAmount())));
            case DISABLED -> messages.send(viewer, "atm.disabled");
        }
        refresh();
    }

    private void give(CashService.Note note) {
        if (note == null) {
            return;
        }
        for (ItemStack left : viewer.getInventory().addItem(plugin.cash().item(note, viewer.getName())).values()) {
            viewer.getWorld().dropItemNaturally(viewer.getLocation(), left);
        }
    }
}
