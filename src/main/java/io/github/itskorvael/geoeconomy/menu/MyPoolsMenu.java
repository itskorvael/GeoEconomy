package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** The pools you have put liquidity into, with your stake and what it is worth now. Click one to trade in it. */
public final class MyPoolsMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;

    public MyPoolsMenu(GeoEconomyPlugin plugin, Player viewer, int page) {
        super(plugin, viewer, 6, title(plugin, viewer, page));
        this.page = page;
    }

    private static Component title(GeoEconomyPlugin plugin, Player viewer, int page) {
        int pages = Math.max(1, (plugin.ledger().positions(viewer.getUniqueId()).size() + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.pools-title", Messages.p("page", page + 1), Messages.p("pages", pages));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Ledger.Position> mine = plugin.ledger().positions(viewer.getUniqueId());
        int start = page * PER_PAGE;
        if (mine.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.pools-empty-name"), messages.getList("menu.pools-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < mine.size(); i++) {
            Ledger.Position position = mine.get(start + i);
            MarketPool pool = position.pool();
            double stake = 100.0 * position.shares() / Math.max(1, pool.totalShares());
            List<net.kyori.adventure.text.Component> lore = new java.util.ArrayList<>(messages.getList("menu.pools-item-lore",
                    Messages.p("stake", String.format(Locale.ROOT, "%.2f%%", stake)),
                    Messages.p("value", plugin.format(pool.a(), position.valueA()) + " + " + plugin.format(pool.b(), position.valueB())),
                    Messages.p("rate", MarketMenu.rate(plugin, pool, pool.a()))));
            long until = plugin.ledger().lockedUntil(pool, viewer.getUniqueId());
            if (until > 0) {
                lore.add(lore.size() - 1, messages.get("menu.pools-locked", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(until - System.currentTimeMillis()))));
            }
            set(i, Icons.item(Icons.forCurrency(plugin, pool.a()),
                    messages.get("menu.market-item-name", Messages.p("a", plugin.nameOf(pool.a())), Messages.p("b", plugin.nameOf(pool.b()))), lore),
                    click -> new TradeMenu(plugin, viewer, pool.key(), 0, null).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new MyPoolsMenu(plugin, viewer, page - 1).open());
        }
        set(47, Icons.item(Material.NETHER_STAR, messages.get("menu.pools-open-name"), messages.getList("menu.pools-open-lore")), click -> new OpenPoolMenu(plugin, viewer).open());
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new HubMenu(plugin, viewer).open());
        if (start + PER_PAGE < mine.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new MyPoolsMenu(plugin, viewer, page + 1).open());
        }
    }
}
