package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.cash.CashListener;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.List;

/** Take money out of your wallet as a paper banknote, or cash the one in your hand. */
public final class CashMenu extends Menu {

    private static final int[] SLOTS = {10, 11, 12};
    private static final int ALL_SLOT = 13;

    private final String currencyId;
    private final Runnable back;

    public CashMenu(GeoEconomyPlugin plugin, Player viewer, String currencyId, Runnable back) {
        super(plugin, viewer, 3, plugin.messages().get("menu.cash-title", Messages.p("name", plugin.nameOf(currencyId))));
        this.currencyId = currencyId;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Currency currency = plugin.ledger().currency(currencyId).orElse(null);
        if (currency == null) {
            dismiss();
            return;
        }
        var rules = plugin.settings().cash();
        long held = plugin.ledger().balance(viewer.getUniqueId(), currencyId);
        set(4, Icons.item(Icons.forCurrency(plugin, currencyId), messages.get("menu.cash-info-name", Messages.p("name", currency.name())),
                messages.getList("menu.cash-info-lore", Messages.p("held", plugin.format(currencyId, held)),
                        Messages.p("min", plugin.format(currencyId, rules.minAmount())), Messages.p("max", plugin.format(currencyId, rules.maxAmount())))));
        List<Integer> percents = plugin.settings().menu().tradePercents();
        for (int i = 0; i < percents.size() && i < SLOTS.length; i++) {
            button(SLOTS[i], messages.get("menu.cash-name", Messages.p("percent", percents.get(i))), held * percents.get(i) / 100);
        }
        button(ALL_SLOT, messages.get("menu.cash-all-name"), held);
        set(16, Icons.item(Material.PAPER, messages.get("menu.cash-hand-name"), messages.getList("menu.cash-hand-lore")), click -> {
            if (CashListener.redeemHeld(plugin, viewer)) {
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
            }
            refresh();
        });
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    private void button(int slot, Component name, long wanted) {
        Messages messages = plugin.messages();
        var rules = plugin.settings().cash();
        long amount = Math.min(wanted, rules.maxAmount());
        if (!rules.enabled() || amount < rules.minAmount()) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, List.of(messages.get("menu.cash-too-small",
                    Messages.p("min", plugin.format(currencyId, rules.minAmount()))))));
            return;
        }
        set(slot, Icons.item(Material.LIME_STAINED_GLASS_PANE, name, messages.getList("menu.cash-lore",
                Messages.p("amount", plugin.format(currencyId, amount)))), click -> withdraw(amount));
    }

    private void withdraw(long amount) {
        Messages messages = plugin.messages();
        if (viewer.getInventory().firstEmpty() == -1) {
            messages.send(viewer, "cash.no-room");
            return;
        }
        CashService.Withdrawal result = plugin.cash().withdraw(viewer.getUniqueId(), currencyId, amount);
        switch (result.result()) {
            case OK -> {
                viewer.getInventory().addItem(plugin.cash().item(result.note(), viewer.getName()));
                messages.send(viewer, "cash.made", Messages.p("amount", plugin.format(currencyId, amount)));
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.0f);
            }
            case INSUFFICIENT -> messages.send(viewer, "pay.insufficient", Messages.p("amount", plugin.format(currencyId, amount)));
            case DISABLED -> messages.send(viewer, "cash.disabled");
            default -> messages.send(viewer, "generic.bad-amount");
        }
        refresh();
    }
}
