package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import io.github.itskorvael.geoeconomy.ledger.Money;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;

/** Every trading pool (or just those of one currency). Click one to trade it. */
public final class MarketMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;
    private final @Nullable String filter;

    public MarketMenu(GeoEconomyPlugin plugin, Player viewer, int page, @Nullable String filter) {
        super(plugin, viewer, 6, title(plugin, page, filter));
        this.page = page;
        this.filter = filter;
    }

    private static List<MarketPool> pools(GeoEconomyPlugin plugin, @Nullable String filter) {
        Ledger ledger = plugin.ledger();
        return filter == null
                ? ledger.pools().stream().sorted(Comparator.comparing(MarketPool::key)).toList()
                : ledger.poolsOf(filter);
    }

    private static Component title(GeoEconomyPlugin plugin, int page, @Nullable String filter) {
        int pages = Math.max(1, (pools(plugin, filter).size() + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.market-title", Messages.p("page", page + 1), Messages.p("pages", pages),
                Messages.p("filter", filter == null ? "" : plugin.nameOf(filter)));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<MarketPool> all = pools(plugin, filter);
        int start = page * PER_PAGE;

        if (all.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.market-empty-name"), messages.getList("menu.market-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < all.size(); i++) {
            MarketPool pool = all.get(start + i);
            set(i, poolItem(pool), click -> new TradeMenu(plugin, viewer, pool.key(), page, filter).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new MarketMenu(plugin, viewer, page - 1, filter).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> {
            if (filter == null) {
                new HubMenu(plugin, viewer).open();
            } else {
                new CurrenciesMenu(plugin, viewer, 0).open();
            }
        });
        if (start + PER_PAGE < all.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new MarketMenu(plugin, viewer, page + 1, filter).open());
        }
    }

    private ItemStack poolItem(MarketPool pool) {
        Messages messages = plugin.messages();
        Ledger ledger = plugin.ledger();
        String a = pool.a();
        String b = pool.b();
        String risk = plugin.riskNote(viewer.getUniqueId(), a, b);
        return Icons.item(Icons.forCurrency(plugin, a),
                messages.get("menu.market-item-name", Messages.p("a", plugin.nameOf(a)), Messages.p("b", plugin.nameOf(b))),
                withWarning(messages, messages.getList("menu.market-item-lore",
                        Messages.p("rate-a", rate(pool, a)), Messages.p("rate-b", rate(pool, b)),
                        Messages.c("change", change(plugin.history().change24h(pool, a))),
                        Messages.p("depth", plugin.format(a, pool.reserve(a)) + " + " + plugin.format(b, pool.reserve(b))),
                        Messages.p("yours", plugin.format(a, ledger.balance(viewer.getUniqueId(), a)) + " / "
                                + plugin.format(b, ledger.balance(viewer.getUniqueId(), b)))), risk, pool));
    }

    private List<Component> withWarning(Messages messages, List<Component> lore, String risk, MarketPool pool) {
        long until = plugin.ledger().haltedUntil(pool);
        if (risk.isEmpty() && until == 0) {
            return lore;
        }
        List<Component> out = new java.util.ArrayList<>(lore);
        if (until > 0) {
            out.add(messages.get("menu.halted-line", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(until - System.currentTimeMillis()))));
        }
        if (!risk.isEmpty()) {
            out.add(messages.get("menu.warn-line", Messages.p("list", risk)));
        }
        return out;
    }

    /** {@code 1.00 GLD = 3.2000 SLV}. */
    static String rate(GeoEconomyPlugin plugin, MarketPool pool, String of) {
        String other = pool.other(of);
        String symbol = plugin.ledger().currency(other).map(c -> c.symbol()).orElse(other);
        return plugin.format(of, 100) + " = " + Money.price(pool.price(of, other)) + " " + symbol;
    }

    private String rate(MarketPool pool, String of) {
        return rate(plugin, pool, of);
    }

    static Component change(OptionalDouble change) {
        if (change.isEmpty()) {
            return Component.text("--", NamedTextColor.GRAY);
        }
        double value = change.getAsDouble();
        return Component.text(String.format(Locale.ROOT, "%+.1f%%", value), value >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED);
    }
}
