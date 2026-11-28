package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;

/**
 * <pre>
 *   /pool open &lt;currencyA&gt; &lt;amountA&gt; &lt;currencyB&gt; &lt;amountB&gt;
 *   /pool list [page]
 *   /pool info &lt;currencyA&gt; &lt;currencyB&gt;
 *   /pool add &lt;currency&gt; &lt;amount&gt; &lt;otherCurrency&gt;     join a pool; the other side is worked out for you
 *   /pool remove &lt;currencyA&gt; &lt;currencyB&gt; &lt;percent&gt;      take back part (or all) of your stake
 *   /pool shares                                       what you have in pools and what it's worth
 * </pre>
 *
 * <p>A pool is what lets two currencies be traded. Opening one puts in both amounts, which also
 * sets the opening rate (e.g. 100 GLD + 500 SLV means 1 GLD = 5 SLV). After that the rate floats:
 * buying a currency raises its price. Anyone can then add liquidity and earns a share of the trading fees
 * that stay in the pool; you can take your stake (plus what it has earned) back out whenever you like.
 * If you issued a currency you can top up your side from its bank.
 */
public final class PoolCommand {

    private static final int PAGE_SIZE = 8;

    private PoolCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("pool")
                .requires(Cmd.perm("geoeconomy.pool"))
                .then(Commands.literal("open")
                        .executes(ctx -> openMenu(ctx, plugin))
                        .then(Commands.argument("a", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("amountA", DoubleArgumentType.doubleArg(0))
                                        .then(Commands.argument("b", new CurrencyArgument())
                                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                                .then(Commands.argument("amountB", DoubleArgumentType.doubleArg(0))
                                                        .executes(ctx -> open(ctx, plugin, false))
                                                        .then(Commands.literal("confirm").executes(ctx -> open(ctx, plugin, true))))))))
                .then(Commands.literal("list")
                        .executes(ctx -> list(ctx, plugin, 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .suggests((ctx, b) -> Cmd.suggestPages(b, plugin.ledger().pools().size(), PAGE_SIZE))
                                .executes(ctx -> list(ctx, plugin, IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("add")
                        .then(Commands.argument("a", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                        .then(Commands.argument("b", new CurrencyArgument())
                                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                                .executes(ctx -> add(ctx, plugin, false))
                                                .then(Commands.literal("confirm").executes(ctx -> add(ctx, plugin, true)))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("a", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("b", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .then(Commands.argument("percent", IntegerArgumentType.integer(1, 100))
                                                .suggests((ctx, b) -> Cmd.suggestEach(b, java.util.List.of("10", "25", "50", "75", "100")))
                                                .executes(ctx -> remove(ctx, plugin))))))
                .then(Commands.literal("shares").executes(ctx -> shares(ctx, plugin)))
                .then(Commands.literal("info")
                        .then(Commands.argument("a", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("b", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .executes(ctx -> info(ctx, plugin)))))
                .build();
    }

    private static int openMenu(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            plugin.messages().send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        new io.github.itskorvael.geoeconomy.menu.OpenPoolMenu(plugin, player).open();
        return Command.SINGLE_SUCCESS;
    }

    private static int open(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean confirmed) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        String aName = StringArgumentType.getString(ctx, "a");
        String bName = StringArgumentType.getString(ctx, "b");
        var a = plugin.ledger().resolve(aName);
        var b = plugin.ledger().resolve(bName);
        if (a.isEmpty() || b.isEmpty()) {
            messages.send(player, "generic.unknown-currency", Messages.p("currency", a.isEmpty() ? aName : bName));
            return 0;
        }
        long amountA = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amountA"));
        long amountB = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amountB"));
        if (amountA < 0 || amountB < 0) {
            messages.send(player, "generic.bad-amount");
            return 0;
        }
        if (warnRisky(ctx, plugin, player, a.get(), b.get(), confirmed)) {
            return 0;
        }

        Ledger.Opened opened = plugin.ledger().openPool(player.getUniqueId(), a.get(), b.get(), amountA, amountB);
        switch (opened.result()) {
            case OK -> {
                MarketPool pool = opened.pool();
                messages.send(player, "pool.opened", Messages.p("a", plugin.format(a.get(), amountA)),
                        Messages.p("b", plugin.format(b.get(), amountB)));
                Bukkit.broadcast(messages.prefixed("pool.announce", Messages.p("player", player.getName()),
                        Messages.p("rate", CurrencyCommand.rateText(plugin, pool, a.get()))));
                return Command.SINGLE_SUCCESS;
            }
            case SAME_CURRENCY -> messages.send(player, "pool.same");
            case EXISTS -> messages.send(player, "pool.exists");
            case TOO_SMALL -> messages.send(player, "pool.too-small",
                    Messages.p("min", Messages.minorText(plugin.settings().exchange().minPoolAmount())));
            case INSUFFICIENT -> messages.send(player, "pool.insufficient");
            case VESTING -> vesting(plugin, player, a.get(), b.get());
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    private static int add(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean confirmed) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        String aName = StringArgumentType.getString(ctx, "a");
        String bName = StringArgumentType.getString(ctx, "b");
        var a = plugin.ledger().resolve(aName);
        var b = plugin.ledger().resolve(bName);
        if (a.isEmpty() || b.isEmpty()) {
            messages.send(player, "generic.unknown-currency", Messages.p("currency", a.isEmpty() ? aName : bName));
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        if (amount <= 0) {
            messages.send(player, "generic.bad-amount");
            return 0;
        }
        if (warnRisky(ctx, plugin, player, a.get(), b.get(), confirmed)) {
            return 0;
        }
        Ledger.Liquidity result = plugin.ledger().addLiquidity(player.getUniqueId(), a.get(), amount, b.get());
        switch (result.result()) {
            case OK -> {
                MarketPool pool = plugin.ledger().pool(a.get(), b.get()).orElseThrow();
                messages.send(player, "pool.added", Messages.p("a", plugin.format(a.get(), result.amountX())),
                        Messages.p("b", plugin.format(b.get(), result.amountY())), Messages.p("share", sharePercent(plugin, pool, player)));
                return Command.SINGLE_SUCCESS;
            }
            case NO_POOL -> messages.send(player, "pool.none", Messages.p("a", plugin.nameOf(a.get())), Messages.p("b", plugin.nameOf(b.get())));
            case INSUFFICIENT -> {
                // Say what the other side would have cost, so the player knows what they were short of.
                messages.send(player, "pool.add-insufficient");
            }
            case TOO_SMALL -> messages.send(player, "pool.add-too-small");
            case VESTING -> vesting(plugin, player, a.get(), b.get());
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    private static int remove(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        String aName = StringArgumentType.getString(ctx, "a");
        String bName = StringArgumentType.getString(ctx, "b");
        var a = plugin.ledger().resolve(aName);
        var b = plugin.ledger().resolve(bName);
        if (a.isEmpty() || b.isEmpty()) {
            messages.send(player, "generic.unknown-currency", Messages.p("currency", a.isEmpty() ? aName : bName));
            return 0;
        }
        Ledger.Liquidity result = plugin.ledger().removeLiquidity(player.getUniqueId(), a.get(), b.get(),
                IntegerArgumentType.getInteger(ctx, "percent"));
        switch (result.result()) {
            case OK -> {
                messages.send(player, "pool.removed", Messages.p("a", plugin.format(a.get(), result.amountX())),
                        Messages.p("b", plugin.format(b.get(), result.amountY())));
                return Command.SINGLE_SUCCESS;
            }
            case NO_POOL -> messages.send(player, "pool.none", Messages.p("a", plugin.nameOf(a.get())), Messages.p("b", plugin.nameOf(b.get())));
            case NOTHING_TO_REMOVE -> messages.send(player, "pool.no-stake");
            case TOO_SMALL -> messages.send(player, "pool.remove-too-small");
            case LOCKED -> messages.send(player, "pool.locked",
                    Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(
                            plugin.ledger().lockedUntil(plugin.ledger().pool(a.get(), b.get()).orElseThrow(), player.getUniqueId()) - System.currentTimeMillis())),
                    Messages.p("days", plugin.settings().safety().poolLockDays()));
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    private static int shares(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        var positions = plugin.ledger().positions(player.getUniqueId());
        if (positions.isEmpty()) {
            messages.send(player, "pool.shares-none");
            return Command.SINGLE_SUCCESS;
        }
        messages.send(player, "pool.shares-header");
        for (Ledger.Position position : positions) {
            MarketPool pool = position.pool();
            messages.sendRaw(player, "pool.shares-line", Messages.p("pair", plugin.nameOf(pool.a()) + " / " + plugin.nameOf(pool.b())),
                    Messages.p("share", sharePercent(plugin, pool, player)),
                    Messages.p("value", plugin.format(pool.a(), position.valueA()) + " + " + plugin.format(pool.b(), position.valueB())));
        }
        return Command.SINGLE_SUCCESS;
    }

    /** Warns when the issuer of either currency still holds most of it; true means the command stopped there and asked for a confirmation. */
    private static boolean warnRisky(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, Player player,
                                     String a, String b, boolean confirmed) {
        String list = plugin.riskNote(player.getUniqueId(), a, b);
        if (list.isEmpty() || confirmed) {
            return false;
        }
        Messages messages = plugin.messages();
        player.sendMessage(messages.prefixed("pool.risky", Messages.p("list", list))
                .append(messages.get("pool.risky-confirm").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/" + ctx.getInput() + " confirm"))));
        return true;
    }

    /** The bank can't put that much into a pool yet: name the currency that is short and when it can. */
    public static void vesting(GeoEconomyPlugin plugin, Player player, String a, String b) {
        String id = plugin.ledger().currency(a).filter(c -> c.issuer().equals(player.getUniqueId())).isPresent() ? a : b;
        plugin.messages().send(player, "pool.vesting", Messages.p("name", plugin.nameOf(id)),
                Messages.p("available", plugin.format(id, plugin.ledger().payoutAvailable(id))),
                Messages.p("perday", plugin.format(id, plugin.ledger().payoutPerDay(id))));
    }

    /** What fraction of a pool a player owns, as text. */
    static String sharePercent(GeoEconomyPlugin plugin, MarketPool pool, Player player) {
        long total = pool.totalShares();
        long mine = plugin.ledger().sharesOf(pool, player.getUniqueId());
        return String.format(java.util.Locale.ROOT, "%.2f%%", total <= 0 ? 0.0 : mine * 100.0 / total);
    }

    private static int list(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, int page) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        List<MarketPool> all = plugin.ledger().pools().stream()
                .sorted(Comparator.comparing(MarketPool::key)).toList();
        if (all.isEmpty()) {
            messages.send(sender, "pool.list-none");
            return Command.SINGLE_SUCCESS;
        }
        int pages = (all.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int shown = Math.min(page, pages);
        messages.send(sender, "pool.list-header", Messages.p("page", shown), Messages.p("pages", pages));
        for (MarketPool pool : all.subList((shown - 1) * PAGE_SIZE, Math.min(all.size(), shown * PAGE_SIZE))) {
            messages.sendRaw(sender, "pool.list-line", Messages.p("rate", CurrencyCommand.rateText(plugin, pool, pool.a())),
                    Messages.c("change", Cmd.change(plugin.history().change24h(pool, pool.a()))),
                    Messages.p("depth", plugin.format(pool.a(), pool.reserve(pool.a())) + " + "
                            + plugin.format(pool.b(), pool.reserve(pool.b()))));
        }
        Cmd.pager(plugin, sender, "/pool list", shown, pages);
        return Command.SINGLE_SUCCESS;
    }

    private static int info(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        String aName = StringArgumentType.getString(ctx, "a");
        String bName = StringArgumentType.getString(ctx, "b");
        var a = plugin.ledger().resolve(aName);
        var b = plugin.ledger().resolve(bName);
        if (a.isEmpty() || b.isEmpty()) {
            messages.send(sender, "generic.unknown-currency", Messages.p("currency", a.isEmpty() ? aName : bName));
            return 0;
        }
        MarketPool pool = plugin.ledger().pool(a.get(), b.get()).orElse(null);
        if (pool == null) {
            messages.send(sender, "pool.none", Messages.p("a", plugin.nameOf(a.get())), Messages.p("b", plugin.nameOf(b.get())));
            return 0;
        }
        messages.send(sender, "pool.info-title", Messages.p("a", plugin.nameOf(pool.a())), Messages.p("b", plugin.nameOf(pool.b())));
        messages.sendRaw(sender, "pool.info-rate", Messages.p("rate", CurrencyCommand.rateText(plugin, pool, pool.a())),
                Messages.c("change", Cmd.change(plugin.history().change24h(pool, pool.a()))));
        messages.sendRaw(sender, "pool.info-rate", Messages.p("rate", CurrencyCommand.rateText(plugin, pool, pool.b())),
                Messages.c("change", Cmd.change(plugin.history().change24h(pool, pool.b()))));
        if (sender instanceof Player viewer) {
            messages.sendRaw(sender, "pool.info-stake", Messages.p("share", sharePercent(plugin, pool, viewer)));
            long until = plugin.ledger().lockedUntil(pool, viewer.getUniqueId());
            if (until > 0) {
                messages.sendRaw(sender, "pool.info-lock", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(until - System.currentTimeMillis())));
            }
            String risk = plugin.riskNote(viewer.getUniqueId(), pool.a(), pool.b());
            if (!risk.isEmpty()) {
                messages.sendRaw(sender, "pool.info-risk", Messages.p("list", risk));
            }
        }
        long paused = plugin.ledger().haltedUntil(pool);
        if (paused > 0) {
            messages.sendRaw(sender, "pool.info-halted", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(paused - System.currentTimeMillis())));
        }
        messages.sendRaw(sender, "pool.info-depth", Messages.p("a", plugin.format(pool.a(), pool.reserve(pool.a()))),
                Messages.p("b", plugin.format(pool.b(), pool.reserve(pool.b()))),
                Messages.p("player", GeoEconomyPlugin.playerName(pool.opener())));
        return Command.SINGLE_SUCCESS;
    }
}
