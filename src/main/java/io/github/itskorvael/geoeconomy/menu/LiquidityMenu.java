package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import io.github.itskorvael.geoeconomy.util.TimeFormat;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Put money into a pool or take your stake out, with buttons that show exactly what goes in or comes back. Adding needs both
 * currencies in the pool's ratio, so each button adds a share of the most you can add. On a pool whose issuer still holds most of a
 * currency the first click only warns; clicking the same button again adds anyway.
 */
public final class LiquidityMenu extends Menu {

    private static final int[] ADD_SLOTS = {10, 11, 12};
    private static final int ADD_ALL_SLOT = 13;
    private static final int[] REMOVE_SLOTS = {19, 20, 21};
    private static final int[] REMOVE_PERCENTS = {25, 50, 100};

    private final String poolKey;
    private final int marketPage;
    private final @Nullable String filter;
    private int armed = -1;

    public LiquidityMenu(GeoEconomyPlugin plugin, Player viewer, String poolKey, int marketPage, @Nullable String filter) {
        super(plugin, viewer, 4, titleOf(plugin, poolKey));
        this.poolKey = poolKey;
        this.marketPage = marketPage;
        this.filter = filter;
    }

    private static Component titleOf(GeoEconomyPlugin plugin, String poolKey) {
        String[] ids = poolKey.split("\\|");
        return plugin.messages().get("menu.liquidity-title", Messages.p("a", plugin.nameOf(ids[0])), Messages.p("b", plugin.nameOf(ids[1])));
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
        long owned = ledger.sharesOf(pool, viewer.getUniqueId());
        long locked = ledger.lockedUntil(pool, viewer.getUniqueId());

        List<Component> info = new ArrayList<>(messages.getList("menu.liquidity-info-lore",
                Messages.p("rate-a", MarketMenu.rate(plugin, pool, a)),
                Messages.p("depth", plugin.format(a, pool.reserve(a)) + " + " + plugin.format(b, pool.reserve(b))),
                Messages.p("stake", String.format(Locale.ROOT, "%.2f%%", pool.totalShares() <= 0 ? 0.0 : owned * 100.0 / pool.totalShares()))));
        if (locked > 0) {
            info.add(messages.get("menu.pools-locked", Messages.p("left", TimeFormat.format(locked - System.currentTimeMillis()))));
        }
        set(4, Icons.item(Icons.forCurrency(plugin, a),
                messages.get("menu.market-item-name", Messages.p("a", plugin.nameOf(a)), Messages.p("b", plugin.nameOf(b))), info));
        String risk = plugin.riskNote(viewer.getUniqueId(), a, b);
        if (!risk.isEmpty()) {
            set(2, Icons.item(Material.REDSTONE_TORCH, messages.get("menu.warn-name"), List.of(messages.get("menu.warn-line", Messages.p("list", risk)))));
        }

        // adding: a share of the most you can add (limited by whichever currency you have less of, at the pool's ratio)
        long maxA = BigInteger.valueOf(pool.reserve(b)) .signum() == 0 ? 0 : Math.min(heldA,
                BigInteger.valueOf(heldB).multiply(BigInteger.valueOf(pool.reserve(a))).divide(BigInteger.valueOf(pool.reserve(b))).longValue());
        List<Integer> percents = plugin.settings().menu().tradePercents();
        for (int i = 0; i < percents.size() && i < ADD_SLOTS.length; i++) {
            addButton(ADD_SLOTS[i], pool, maxA * percents.get(i) / 100, messages.get("menu.liquidity-add-name", Messages.p("percent", percents.get(i))), risk);
        }
        addButton(ADD_ALL_SLOT, pool, maxA, messages.get("menu.liquidity-add-all-name"), risk);

        // taking out
        for (int i = 0; i < REMOVE_SLOTS.length; i++) {
            removeButton(REMOVE_SLOTS[i], pool, REMOVE_PERCENTS[i], owned, locked);
        }
        set(31, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new TradeMenu(plugin, viewer, poolKey, marketPage, filter).open());
    }

    private void addButton(int slot, MarketPool pool, long amountA, Component name, String risk) {
        Messages messages = plugin.messages();
        String a = pool.a();
        String b = pool.b();
        long reserveA = pool.reserve(a);
        long amountB = amountA <= 0 ? 0 : BigInteger.valueOf(amountA).multiply(BigInteger.valueOf(pool.reserve(b)))
                .add(BigInteger.valueOf(reserveA - 1)).divide(BigInteger.valueOf(reserveA)).longValue();
        long shares = amountA <= 0 ? 0 : BigInteger.valueOf(pool.totalShares()).multiply(BigInteger.valueOf(amountA))
                .divide(BigInteger.valueOf(reserveA)).longValue();
        if (amountA <= 0 || amountB <= 0 || shares <= 0) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, List.of(messages.get("menu.liquidity-add-none"))));
            return;
        }
        double after = 100.0 * shares / (pool.totalShares() + shares);
        List<Component> lore = new ArrayList<>(messages.getList("menu.liquidity-add-lore",
                Messages.p("a", plugin.format(a, amountA)), Messages.p("b", plugin.format(b, amountB)),
                Messages.p("share", String.format(Locale.ROOT, "%.2f%%", after))));
        boolean needsConfirm = !risk.isEmpty();
        if (needsConfirm) {
            lore.add(messages.get(armed == slot ? "menu.liquidity-add-armed" : "menu.liquidity-add-confirm"));
        }
        set(slot, Icons.item(armed == slot ? Material.YELLOW_STAINED_GLASS_PANE : Material.LIME_STAINED_GLASS_PANE, name, lore), click -> {
            if (needsConfirm && armed != slot) {
                armed = slot;
                refresh();
                return;
            }
            armed = -1;
            add(amountA);
        });
    }

    private void add(long amountA) {
        Messages messages = plugin.messages();
        MarketPool pool = pool();
        if (pool == null) {
            refresh();
            return;
        }
        String a = pool.a();
        String b = pool.b();
        Ledger.Liquidity result = plugin.ledger().addLiquidity(viewer.getUniqueId(), a, amountA, b);
        switch (result.result()) {
            case OK -> {
                messages.send(viewer, "pool.added", Messages.p("a", plugin.format(a, result.amountX())), Messages.p("b", plugin.format(b, result.amountY())),
                        Messages.p("share", io.github.itskorvael.geoeconomy.command.PoolShare.percent(plugin, pool, viewer)));
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.4f);
            }
            case INSUFFICIENT -> messages.send(viewer, "pool.add-insufficient");
            case TOO_SMALL -> messages.send(viewer, "pool.add-too-small");
            case VESTING -> messages.send(viewer, "pool.vesting", Messages.p("name", plugin.nameOf(a)),
                    Messages.p("available", plugin.format(a, plugin.ledger().payoutAvailable(a))), Messages.p("perday", plugin.format(a, plugin.ledger().payoutPerDay(a))));
            default -> messages.send(viewer, "generic.bad-amount");
        }
        refresh();
    }

    private void removeButton(int slot, MarketPool pool, int percent, long owned, long locked) {
        Messages messages = plugin.messages();
        Component name = messages.get("menu.liquidity-remove-name", Messages.p("percent", percent));
        if (owned <= 0) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, List.of(messages.get("menu.liquidity-remove-none"))));
            return;
        }
        if (locked > 0) {
            set(slot, Icons.item(Material.RED_STAINED_GLASS_PANE, name, List.of(messages.get("menu.liquidity-remove-locked",
                    Messages.p("left", TimeFormat.format(locked - System.currentTimeMillis()))))), click -> remove(percent));
            return;
        }
        long burn = percent >= 100 ? owned : owned * percent / 100;
        BigInteger total = BigInteger.valueOf(Math.max(1, pool.totalShares()));
        long outA = BigInteger.valueOf(pool.reserve(pool.a())).multiply(BigInteger.valueOf(burn)).divide(total).longValue();
        long outB = BigInteger.valueOf(pool.reserve(pool.b())).multiply(BigInteger.valueOf(burn)).divide(total).longValue();
        if (outA <= 0 || outB <= 0) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, List.of(messages.get("menu.liquidity-remove-small"))));
            return;
        }
        set(slot, Icons.item(Material.ORANGE_STAINED_GLASS_PANE, name, messages.getList("menu.liquidity-remove-lore",
                Messages.p("a", plugin.format(pool.a(), outA)), Messages.p("b", plugin.format(pool.b(), outB)))), click -> remove(percent));
    }

    private void remove(int percent) {
        Messages messages = plugin.messages();
        MarketPool pool = pool();
        if (pool == null) {
            refresh();
            return;
        }
        Ledger ledger = plugin.ledger();
        Ledger.Liquidity result = ledger.removeLiquidity(viewer.getUniqueId(), pool.a(), pool.b(), percent);
        switch (result.result()) {
            case OK -> {
                messages.send(viewer, "pool.removed", Messages.p("a", plugin.format(pool.a(), result.amountX())), Messages.p("b", plugin.format(pool.b(), result.amountY())));
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.0f);
            }
            case LOCKED -> messages.send(viewer, "pool.locked", Messages.p("left", TimeFormat.format(ledger.lockedUntil(pool, viewer.getUniqueId()) - System.currentTimeMillis())),
                    Messages.p("days", plugin.settings().safety().poolLockDays()));
            case NOTHING_TO_REMOVE -> messages.send(viewer, "pool.no-stake");
            case TOO_SMALL -> messages.send(viewer, "pool.remove-too-small");
            default -> messages.send(viewer, "generic.bad-amount");
        }
        if (ledger.pool(pool.a(), pool.b()).isEmpty()) {
            new MarketMenu(plugin, viewer, marketPage, filter).open(); // the last provider left: the pool is gone
            return;
        }
        refresh();
    }
}
