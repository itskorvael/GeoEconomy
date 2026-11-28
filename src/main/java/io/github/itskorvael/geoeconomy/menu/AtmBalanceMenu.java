package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What you hold, as the ATM shows it. Display only. */
public final class AtmBalanceMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;
    private final Runnable back;

    public AtmBalanceMenu(GeoEconomyPlugin plugin, Player viewer, int page, Runnable back) {
        super(plugin, viewer, 6, plugin.messages().get("menu.atm-balance-title"));
        this.page = page;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Map.Entry<String, Long>> held = new ArrayList<>(plugin.ledger().balances(viewer.getUniqueId()).entrySet());
        held.removeIf(e -> e.getValue() <= 0 || plugin.ledger().currency(e.getKey()).isEmpty());
        held.sort((x, y) -> {
            int byAmount = Long.compare(y.getValue(), x.getValue());
            return byAmount != 0 ? byAmount : plugin.nameOf(x.getKey()).toLowerCase(Locale.ROOT).compareTo(plugin.nameOf(y.getKey()).toLowerCase(Locale.ROOT));
        });
        int start = page * PER_PAGE;
        if (held.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.wallet-empty-name"), messages.getList("menu.wallet-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < held.size(); i++) {
            Map.Entry<String, Long> entry = held.get(start + i);
            Currency currency = plugin.ledger().currency(entry.getKey()).orElseThrow();
            List<Component> lore = new ArrayList<>(messages.getList("menu.atm-balance-item-lore", Messages.p("amount", plugin.format(currency.id(), entry.getValue()))));
            plugin.worthText(currency.id(), entry.getValue()).ifPresent(worth -> lore.add(messages.get("menu.wallet-worth-line", Messages.p("worth", worth))));
            set(i, Icons.item(Icons.forCurrency(plugin, currency.id()),
                    messages.get("menu.wallet-item-name", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol())), lore));
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new AtmBalanceMenu(plugin, viewer, page - 1, back).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if (start + PER_PAGE < held.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new AtmBalanceMenu(plugin, viewer, page + 1, back).open());
        }
    }
}
