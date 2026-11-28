package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** How much to take out as a banknote (or put into a savings bond) at an ATM. The ATM's fee comes on top. */
public final class AtmAmountMenu extends Menu {

    private static final int[] SLOTS = {10, 11, 12};
    private static final int ALL_SLOT = 13;
    private static final int TYPE_SLOT = 14;

    private final Atm atm;
    private final String currencyId;
    private final boolean bond;
    private final Runnable back;

    public AtmAmountMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, String currencyId, boolean bond, Runnable back) {
        super(plugin, viewer, 3, plugin.messages().get(bond ? "menu.atm-bond-title" : "menu.atm-withdraw-title"));
        this.atm = atm;
        this.currencyId = currencyId;
        this.bond = bond;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Currency currency = plugin.ledger().currency(currencyId).orElse(null);
        Atm now = plugin.atms().current(atm);
        if (currency == null || now == null) {
            dismiss();
            return;
        }
        var rules = plugin.settings().cash();
        long held = plugin.ledger().balance(viewer.getUniqueId(), currencyId);
        long afford = plugin.atms().affordable(now, viewer.getUniqueId(), held);
        List<Component> info = new ArrayList<>(messages.getList("menu.atm-amount-info-lore", Messages.p("held", plugin.format(currencyId, held)),
                Messages.p("min", plugin.format(currencyId, rules.minAmount())), Messages.p("max", plugin.format(currencyId, rules.maxAmount())),
                Messages.p("fee", now.owner().equals(viewer.getUniqueId()) ? "0%" : Atm.percent(now.feeBps()))));
        if (bond) {
            info.add(messages.get("menu.atm-bond-rate", Messages.p("percent", Atm.percent(currency.bondBps())), Messages.p("days", plugin.settings().bonds().days())));
        }
        set(4, Icons.item(Icons.forCurrency(plugin, currencyId), messages.get("menu.atm-amount-info-name", Messages.p("name", currency.name())), info));
        List<Integer> percents = plugin.settings().menu().tradePercents();
        for (int i = 0; i < percents.size() && i < SLOTS.length; i++) {
            button(SLOTS[i], messages.get("menu.atm-amount-name", Messages.p("percent", percents.get(i))), Math.min(held * percents.get(i) / 100, afford), now);
        }
        button(ALL_SLOT, messages.get("menu.atm-amount-all"), afford, now);
        set(TYPE_SLOT, Icons.item(Material.NAME_TAG, messages.get("menu.atm-type-name"), messages.getList("menu.atm-type-lore")), click -> typeAmount());
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    private void button(int slot, Component name, long wanted, Atm now) {
        Messages messages = plugin.messages();
        var rules = plugin.settings().cash();
        long amount = Math.min(wanted, rules.maxAmount());
        if (!rules.enabled() || amount < rules.minAmount()) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, List.of(messages.get("menu.cash-too-small",
                    Messages.p("min", plugin.format(currencyId, rules.minAmount()))))));
            return;
        }
        long fee = now.feeFor(viewer.getUniqueId(), amount);
        set(slot, Icons.item(Material.LIME_STAINED_GLASS_PANE, name, messages.getList(bond ? "menu.atm-bond-lore-button" : "menu.atm-amount-lore",
                Messages.p("amount", plugin.format(currencyId, amount)), Messages.p("fee", plugin.format(currencyId, fee)),
                Messages.p("total", plugin.format(currencyId, amount + fee)))), click -> take(amount));
    }

    /** Closes the screen and asks for the amount in chat; whatever is typed is taken out exactly as a click would. */
    private void typeAmount() {
        Messages messages = plugin.messages();
        var rules = plugin.settings().cash();
        long held = plugin.ledger().balance(viewer.getUniqueId(), currencyId);
        messages.send(viewer, "atm.type-prompt", Messages.p("min", plugin.format(currencyId, rules.minAmount())),
                Messages.p("max", plugin.format(currencyId, rules.maxAmount())), Messages.p("held", plugin.format(currencyId, held)));
        AtmAmountMenu again = new AtmAmountMenu(plugin, viewer, atm, currencyId, bond, back);
        plugin.prompts().ask(viewer, text -> {
            Atm now = plugin.atms().current(atm);
            long most = now == null ? 0 : Math.min(plugin.atms().affordable(now, viewer.getUniqueId(),
                    plugin.ledger().balance(viewer.getUniqueId(), currencyId)), rules.maxAmount());
            long amount = Prompts.amount(text, most);
            again.open();
            if (amount <= 0) {
                messages.send(viewer, "generic.bad-amount");
                return;
            }
            again.take(amount);
        }, again::open);
    }

    private void take(long amount) {
        Messages messages = plugin.messages();
        if (viewer.getInventory().firstEmpty() == -1) {
            messages.send(viewer, "cash.no-room");
            return;
        }
        long fee = atm.feeFor(viewer.getUniqueId(), amount);
        CashService.Withdrawal result = plugin.atms().withdraw(atm, viewer.getUniqueId(), currencyId, amount, bond);
        switch (result.result()) {
            case OK -> {
                var note = result.note();
                viewer.getInventory().addItem(plugin.cash().item(note, viewer.getName()));
                if (bond) {
                    messages.send(viewer, "bond.bought", Messages.p("amount", plugin.format(currencyId, amount)),
                            Messages.p("full", plugin.format(currencyId, note.amount() + note.bonus())), Messages.p("days", plugin.settings().bonds().days()));
                } else {
                    messages.send(viewer, "cash.made", Messages.p("amount", plugin.format(currencyId, amount)));
                }
                if (fee > 0) {
                    messages.send(viewer, "atm.fee-paid", Messages.p("fee", plugin.format(currencyId, fee)), Messages.p("owner", GeoEconomyPlugin.playerName(atm.owner())));
                }
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.0f);
            }
            case INSUFFICIENT -> messages.send(viewer, "pay.insufficient", Messages.p("amount", plugin.format(currencyId, amount + fee)));
            case TOO_SMALL -> messages.send(viewer, "cash.too-small", Messages.p("min", plugin.format(currencyId, plugin.settings().cash().minAmount())));
            case TOO_BIG -> messages.send(viewer, "cash.too-big", Messages.p("max", plugin.format(currencyId, plugin.settings().cash().maxAmount())));
            case NO_BONDS -> messages.send(viewer, "bond.none", Messages.p("name", plugin.nameOf(currencyId)));
            case BANK_SHORT -> messages.send(viewer, "bond.bank-short", Messages.p("name", plugin.nameOf(currencyId)));
            case DISABLED -> messages.send(viewer, "atm.disabled");
            default -> messages.send(viewer, "generic.bad-amount");
        }
        refresh();
    }
}
