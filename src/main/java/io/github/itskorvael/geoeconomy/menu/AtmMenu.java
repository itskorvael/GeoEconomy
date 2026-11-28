package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** The front screen of an ATM: balance, withdraw, deposit, savings bond. */
public final class AtmMenu extends Menu {

    private final Atm atm;

    public AtmMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm) {
        super(plugin, viewer, 3, plugin.messages().get("menu.atm-title"));
        this.atm = atm;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Atm now = plugin.atms().current(atm);
        if (now == null) { // taken down while the screen was open
            dismiss();
            return;
        }
        set(4, Icons.item(Material.BARREL, messages.get("menu.atm-info-name"), messages.getList("menu.atm-info-lore",
                Messages.p("owner", GeoEconomyPlugin.playerName(now.owner())), Messages.p("fee", Atm.percent(now.feeBps())),
                Messages.p("uses", now.uses()))));
        Runnable home = () -> new AtmMenu(plugin, viewer, atm).open();
        set(10, Icons.item(Material.GOLD_INGOT, messages.get("menu.atm-balance-name"), messages.getList("menu.atm-balance-lore")),
                click -> new AtmBalanceMenu(plugin, viewer, 0, home).open());
        set(12, Icons.item(Material.PAPER, messages.get("menu.atm-withdraw-name"), messages.getList("menu.atm-withdraw-lore", Messages.p("fee", Atm.percent(now.feeBps())))),
                click -> new AtmCurrencyMenu(plugin, viewer, atm, false, home).open());
        set(14, Icons.item(Material.HOPPER, messages.get("menu.atm-deposit-name"), messages.getList("menu.atm-deposit-lore")),
                click -> new AtmDepositMenu(plugin, viewer, atm, home).open());
        set(16, Icons.item(Material.BOOK, messages.get("menu.atm-bond-name"), messages.getList("menu.atm-bond-lore",
                Messages.p("days", plugin.settings().bonds().days()))),
                click -> new AtmCurrencyMenu(plugin, viewer, atm, true, home).open());
        set(22, Icons.item(Material.MAP, messages.get("menu.atm-note-exchange-name"), messages.getList("menu.atm-note-exchange-lore",
                Messages.p("fee", Atm.percent(now.feeBps())))), click -> exchangeNote(home));
        set(24, Icons.item(Material.BUNDLE, messages.get("menu.atm-combine-name"), messages.getList("menu.atm-combine-lore")),
                click -> new AtmCombineMenu(plugin, viewer, atm, home).open());
        set(26, Icons.item(Material.BARRIER, messages.get("menu.atm-close")), click -> viewer.closeInventory());
    }

    /** A banknote you carry: pick it, then the currency to turn it into. */
    private void exchangeNote(Runnable home) {
        if (allowed()) {
            new AtmNoteMenu(plugin, viewer, atm, home).open();
        }
    }

    private boolean allowed() {
        if (!viewer.hasPermission("geoeconomy.exchange")) {
            plugin.messages().send(viewer, "atm.exchange-denied");
            return false;
        }
        return true;
    }
}
