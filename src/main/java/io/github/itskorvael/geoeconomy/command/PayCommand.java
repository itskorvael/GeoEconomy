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
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * {@code /pay <player> <amount> [currency]}. Leave the currency out and it uses the one you hold,
 * if you only hold one.
 */
public final class PayCommand {

    private PayCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("pay")
                .requires(Cmd.perm("geoeconomy.pay"))
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests(Cmd::suggestPlayers)
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                .executes(ctx -> pay(ctx, plugin, null))
                                .then(Commands.argument("currency", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .executes(ctx -> pay(ctx, plugin, StringArgumentType.getString(ctx, "currency"))))))
                .build();
    }

    private static int pay(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, String currencyName) {
        Messages messages = plugin.messages();
        Player sender = Cmd.player(ctx);
        if (sender == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        String targetName = StringArgumentType.getString(ctx, "player");
        OfflinePlayer target = Cmd.resolve(targetName);
        if (target == null) {
            messages.send(sender, "generic.unknown-player", Messages.p("player", targetName));
            return 0;
        }

        String currency;
        if (currencyName != null) {
            var resolved = plugin.ledger().resolve(currencyName);
            if (resolved.isEmpty()) {
                messages.send(sender, "generic.unknown-currency", Messages.p("currency", currencyName));
                return 0;
            }
            currency = resolved.get();
        } else {
            var held = plugin.ledger().balances(sender.getUniqueId());
            if (held.size() != 1) {
                messages.send(sender, "pay.which-currency");
                return 0;
            }
            currency = held.keySet().iterator().next();
        }

        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        if (amount < 0) {
            messages.send(sender, "generic.bad-amount");
            return 0;
        }
        long min = plugin.settings().pay().minAmount();
        if (amount < min) {
            messages.send(sender, "pay.too-small", Messages.p("min", plugin.format(currency, min)));
            return 0;
        }

        Ledger.TransferResult result = plugin.ledger().transfer(sender.getUniqueId(), target.getUniqueId(), currency, amount);
        String shown = plugin.format(currency, amount);
        String name = target.getName() != null ? target.getName() : targetName;
        switch (result) {
            case OK -> {
                messages.send(sender, "pay.sent", Messages.p("player", name), Messages.p("amount", shown));
                Player online = target.getPlayer();
                if (online != null) {
                    messages.send(online, "pay.received", Messages.p("player", sender.getName()),
                            Messages.p("amount", shown));
                }
                return Command.SINGLE_SUCCESS;
            }
            case SAME_ACCOUNT -> messages.send(sender, "pay.self");
            case INSUFFICIENT -> messages.send(sender, "pay.insufficient", Messages.p("amount", shown));
            default -> messages.send(sender, "generic.bad-amount");
        }
        return 0;
    }
}
