package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Trade across one pool in either direction. The top row of buttons pays a percentage of what you
 * hold of the first currency, the bottom row the same for the second. Each button shows what you
 * would get right now, and the screen redraws after each click.
 */
public final class TradeMenu extends Menu {

    private static final int[] A_SLOTS = {10, 11, 12};
    private static final int A_ALL_SLOT = 13;
    private static final int A_TYPE_SLOT = 14;
    private static final int[] B_SLOTS = {19, 20, 21};
    private static final int B_ALL_SLOT = 22;
    private static final int B_TYPE_SLOT = 23;

    private final String poolKey;
    private final int marketPage;
    private final @Nullable String filter;

    public TradeMenu(GeoEconomyPlugin plugin, Player viewer, String poolKey, int marketPage, @Nullable String filter) {
        super(plugin, viewer, 4, titleOf(plugin, poolKey));
        this.poolKey = poolKey;
        this.marketPage = marketPage;
        this.filter = filter;
    }

    private static Component titleOf(GeoEconomyPlugin plugin, String poolKey) {
        String[] ids = poolKey.split("\\|");
        return plugin.messages().get("menu.trade-title", Messages.p("a", plugin.nameOf(ids[0])), Messages.p("b", plugin.nameOf(ids[1])));
    }

    private MarketPool pool() {
        String[] ids = poolKey.split("\\|");
        return plugin.ledger().pool(ids[0], ids[1]).orElse(null);
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Ledger ledger = plugin.ledger();
        MarketPool pool = pool();
        if (pool == null) {
            new MarketMenu(plugin, viewer, marketPage, filter).open();
            return;
        }
        String a = pool.a();
        String b = pool.b();
        long heldA = ledger.balance(viewer.getUniqueId(), a);
        long heldB = ledger.balance(viewer.getUniqueId(), b);

        set(4, Icons.item(Icons.forCurrency(plugin, a),
                messages.get("menu.market-item-name", Messages.p("a", plugin.nameOf(a)), Messages.p("b", plugin.nameOf(b))),
                withStake(messages.getList("menu.trade-info-lore",
                        Messages.p("rate-a", MarketMenu.rate(plugin, pool, a)), Messages.p("rate-b", MarketMenu.rate(plugin, pool, b)),
                        Messages.c("change", MarketMenu.change(plugin.history().change24h(pool, a))),
                        Messages.p("depth", plugin.format(a, pool.reserve(a)) + " + " + plugin.format(b, pool.reserve(b))),
                        Messages.p("player", GeoEconomyPlugin.playerName(pool.opener()))), pool)));
        set(25, Icons.item(Material.CAULDRON, messages.get("menu.trade-liquidity-name"), messages.getList("menu.trade-liquidity-lore")),
                click -> new LiquidityMenu(plugin, viewer, poolKey, marketPage, filter).open());
        String risk = plugin.riskNote(viewer.getUniqueId(), a, b);
        if (!risk.isEmpty()) {
            set(2, Icons.item(Material.REDSTONE_TORCH, messages.get("menu.warn-name"), List.of(messages.get("menu.warn-line", Messages.p("list", risk)))));
        }
        set(16, Icons.item(Material.GOLD_INGOT, messages.get("menu.trade-wallet-name"),
                messages.getList("menu.trade-wallet-lore", Messages.p("a", plugin.format(a, heldA)), Messages.p("b", plugin.format(b, heldB)))));

        row(a, b, heldA, A_SLOTS, A_ALL_SLOT, A_TYPE_SLOT);
        row(b, a, heldB, B_SLOTS, B_ALL_SLOT, B_TYPE_SLOT);
        set(31, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new MarketMenu(plugin, viewer, marketPage, filter).open());
    }

    /** Adds what the viewer owns of this pool, and any lock, to the info lines. */
    private List<Component> withStake(List<Component> lore, MarketPool pool) {
        Messages messages = plugin.messages();
        List<Component> out = new ArrayList<>(lore);
        out.add(messages.get("menu.trade-stake", Messages.p("share", io.github.itskorvael.geoeconomy.command.PoolShare.percent(plugin, pool, viewer))));
        long locked = plugin.ledger().lockedUntil(pool, viewer.getUniqueId());
        if (locked > 0) {
            out.add(messages.get("menu.pools-locked", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(locked - System.currentTimeMillis()))));
        }
        return out;
    }

    /** One row of buttons that pay away a percentage of {@code from}. */
    private void row(String from, String to, long held, int[] slots, int allSlot, int typeSlot) {
        Messages messages = plugin.messages();
        List<Integer> percents = plugin.settings().menu().tradePercents();
        for (int i = 0; i < percents.size(); i++) {
            long amount = held * percents.get(i) / 100;
            button(slots[i], messages.get("menu.trade-name", Messages.p("percent", percents.get(i)),
                    Messages.p("amount", plugin.format(from, amount)), Messages.p("to", plugin.nameOf(to))), from, to, amount);
        }
        button(allSlot, messages.get("menu.trade-all-name", Messages.p("amount", plugin.format(from, held)),
                Messages.p("to", plugin.nameOf(to))), from, to, held);
        set(typeSlot, Icons.item(Material.NAME_TAG, messages.get("menu.trade-type-name", Messages.p("from", plugin.nameOf(from))),
                messages.getList("menu.trade-type-lore", Messages.p("to", plugin.nameOf(to)))), click -> typeAmount(from, to));
    }

    /** Closes the screen and asks for the amount in chat; whatever is typed is traded exactly as a click on a button would. */
    private void typeAmount(String from, String to) {
        Messages messages = plugin.messages();
        messages.send(viewer, "exchange.type-prompt", Messages.p("from", plugin.nameOf(from)), Messages.p("to", plugin.nameOf(to)),
                Messages.p("held", plugin.format(from, plugin.ledger().balance(viewer.getUniqueId(), from))));
        TradeMenu again = new TradeMenu(plugin, viewer, poolKey, marketPage, filter);
        plugin.prompts().ask(viewer, text -> {
            long amount = Prompts.amount(text, plugin.ledger().balance(viewer.getUniqueId(), from));
            again.open();
            if (amount <= 0) {
                messages.send(viewer, "generic.bad-amount");
                return;
            }
            again.trade(from, to, amount);
        }, again::open);
    }

    private void button(int slot, Component name, String from, String to, long amount) {
        Messages messages = plugin.messages();
        if (amount <= 0) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, List.of(messages.get("menu.trade-none", Messages.p("name", plugin.nameOf(from))))),
                    click -> trade(from, to, amount));
            return;
        }
        var quote = plugin.ledger().quote(from, to, amount);
        Component lore = switch (quote.result()) {
            case OK -> messages.get("menu.trade-lore", Messages.p("out", plugin.format(to, quote.out())));
            case HALTED -> messages.get("menu.halted", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(
                    Math.max(60_000, plugin.ledger().haltLeft(from, to)))));
            case TOO_BIG -> messages.get("menu.too-big", Messages.p("max", plugin.format(from, plugin.ledger().maxTrade(from, to))));
            default -> messages.get("menu.too-small");
        };
        set(slot, Icons.item(Material.LIME_STAINED_GLASS_PANE, name, List.of(lore)), click -> trade(from, to, amount));
    }

    /** Runs the trade, tells the player what happened in chat, and redraws so the numbers are current. */
    private void trade(String from, String to, long amount) {
        Messages messages = plugin.messages();
        Ledger.Swap swap = plugin.ledger().exchange(viewer.getUniqueId(), from, to, amount);
        switch (swap.result()) {
            case OK -> {
                messages.send(viewer, "exchange.done", Messages.p("in", plugin.format(from, swap.in())),
                        Messages.p("out", plugin.format(to, swap.out())));
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
            }
            case INSUFFICIENT -> messages.send(viewer, "exchange.insufficient", Messages.p("amount", plugin.format(from, amount)));
            case TOO_SMALL -> messages.send(viewer, "exchange.too-small");
            case HALTED -> messages.send(viewer, "exchange.halted", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(
                    Math.max(60_000, plugin.ledger().haltLeft(from, to)))));
            case TOO_BIG -> messages.send(viewer, "exchange.too-big",
                    Messages.p("limit", String.format(java.util.Locale.ROOT, "%.0f%%", plugin.settings().safety().maxImpactPercent())),
                    Messages.p("max", plugin.format(from, plugin.ledger().maxTrade(from, to))));
            default -> messages.send(viewer, "generic.bad-amount");
        }
        refresh();
    }
}
