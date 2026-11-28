package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pick which currency to take out as a banknote, or to buy a savings bond in (only currencies whose issuer pays interest). */
public final class AtmCurrencyMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final Atm atm;
    private final boolean bond;
    private final Runnable back;
    private final int page;

    public AtmCurrencyMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, boolean bond, Runnable back) {
        this(plugin, viewer, atm, bond, back, 0);
    }

    private AtmCurrencyMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, boolean bond, Runnable back, int page) {
        super(plugin, viewer, 6, plugin.messages().get(bond ? "menu.atm-bond-title" : "menu.atm-withdraw-title"));
        this.atm = atm;
        this.bond = bond;
        this.back = back;
        this.page = page;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Map.Entry<String, Long>> held = new ArrayList<>(plugin.ledger().balances(viewer.getUniqueId()).entrySet());
        held.removeIf(e -> e.getValue() <= 0 || plugin.ledger().currency(e.getKey()).isEmpty()
                || (bond && (!plugin.settings().bonds().enabled() || plugin.ledger().currency(e.getKey()).get().bondBps() <= 0)));
        held.sort((x, y) -> {
            int byAmount = Long.compare(y.getValue(), x.getValue());
            return byAmount != 0 ? byAmount : plugin.nameOf(x.getKey()).toLowerCase(Locale.ROOT).compareTo(plugin.nameOf(y.getKey()).toLowerCase(Locale.ROOT));
        });
        int start = page * PER_PAGE;
        if (held.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get(bond ? "menu.atm-no-bonds-name" : "menu.wallet-empty-name"),
                    messages.getList(bond ? "menu.atm-no-bonds-lore" : "menu.wallet-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < held.size(); i++) {
            Map.Entry<String, Long> entry = held.get(start + i);
            Currency currency = plugin.ledger().currency(entry.getKey()).orElseThrow();
            List<Component> lore = new ArrayList<>(messages.getList("menu.atm-balance-item-lore", Messages.p("amount", plugin.format(currency.id(), entry.getValue()))));
            if (bond) {
                lore.add(messages.get("menu.atm-bond-rate", Messages.p("percent", Atm.percent(currency.bondBps())), Messages.p("days", plugin.settings().bonds().days())));
            }
            lore.add(messages.get("menu.atm-pick-line"));
            set(i, Icons.item(Icons.forCurrency(plugin, currency.id()),
                    messages.get("menu.wallet-item-name", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol())), lore),
                    click -> new AtmAmountMenu(plugin, viewer, atm, currency.id(), bond, () -> new AtmCurrencyMenu(plugin, viewer, atm, bond, back, page).open()).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new AtmCurrencyMenu(plugin, viewer, atm, bond, back, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if (start + PER_PAGE < held.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new AtmCurrencyMenu(plugin, viewer, atm, bond, back, page + 1).open());
        }
    }
}
