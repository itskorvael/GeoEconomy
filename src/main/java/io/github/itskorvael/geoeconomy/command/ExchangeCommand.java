package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.entity.Player;

/**
 * {@code /exchange <from> <to> <amount>} converts {@code amount} of {@code from} into {@code to}
 * at the current pool prices. If the two currencies have no pool of their own it goes through
 * one other currency that has pools with both. A fee goes to the bank of the currency you pay in.
 */
public final class ExchangeCommand {

    private ExchangeCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("exchange")
                .requires(Cmd.perm("geoeconomy.exchange"))
                .executes(ctx -> openMarket(ctx, plugin))
                .then(Commands.argument("from", new CurrencyArgument())
                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                        .then(Commands.argument("to", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                        .executes(ctx -> exchange(ctx, plugin)))))
                .build();
    }

    /** {@code /exchange} on its own: the market menu, where a pair is picked and the amount can be clicked or typed. */
    private static int openMarket(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            plugin.messages().send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        new io.github.itskorvael.geoeconomy.menu.MarketMenu(plugin, player, 0, null).open();
        return Command.SINGLE_SUCCESS;
    }

    private static int exchange(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        String fromName = StringArgumentType.getString(ctx, "from");
        String toName = StringArgumentType.getString(ctx, "to");
        var from = plugin.ledger().resolve(fromName);
        var to = plugin.ledger().resolve(toName);
        if (from.isEmpty() || to.isEmpty()) {
            messages.send(player, "generic.unknown-currency", Messages.p("currency", from.isEmpty() ? fromName : toName));
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        if (amount <= 0) {
            messages.send(player, "generic.bad-amount");
            return 0;
        }

        Ledger.Swap swap = plugin.ledger().exchange(player.getUniqueId(), from.get(), to.get(), amount);
        if (swap.result() == Ledger.SwapResult.OK) {
            send(plugin, player, swap, from.get(), to.get(), "exchange.done");
            return Command.SINGLE_SUCCESS;
        }
        failure(plugin, player, swap, from.get(), to.get(), amount);
        return 0;
    }

    static void send(GeoEconomyPlugin plugin, org.bukkit.command.CommandSender to, Ledger.Swap swap, String from,
                     String target, String key) {
        var in = Messages.p("in", plugin.format(from, swap.in()));
        var out = Messages.p("out", plugin.format(target, swap.out()));
        if (swap.routed()) {
            plugin.messages().send(to, key + "-via", in, out, Messages.p("via", plugin.nameOf(swap.hops().get(0).to())));
        } else {
            plugin.messages().send(to, key, in, out);
        }
    }

    static void failure(GeoEconomyPlugin plugin, org.bukkit.command.CommandSender to, Ledger.Swap swap, String from, String target, long amount) {
        Messages messages = plugin.messages();
        switch (swap.result()) {
            case SAME_CURRENCY -> messages.send(to, "exchange.same");
            case NO_ROUTE -> messages.send(to, "exchange.no-route");
            case TOO_SMALL -> messages.send(to, "exchange.too-small");
            case HALTED -> messages.send(to, "exchange.halted", Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(
                    Math.max(60_000, plugin.ledger().haltLeft(from, target)))));
            case TOO_BIG -> messages.send(to, "exchange.too-big", Messages.p("limit", String.format(java.util.Locale.ROOT, "%.0f%%", plugin.settings().safety().maxImpactPercent())),
                    Messages.p("max", plugin.format(from, plugin.ledger().maxTrade(from, target))));
            case INSUFFICIENT -> messages.send(to, "exchange.insufficient", Messages.p("amount", plugin.format(from, amount)));
            default -> messages.send(to, "generic.bad-amount");
        }
    }
}
