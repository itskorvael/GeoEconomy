package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;

/**
 * <pre>
 *   /balance            everything you hold, one line per currency
 *   /balance &lt;player&gt;   someone else's
 * </pre>
 */
public final class BalanceCommand {

    private static final String USE = "geoeconomy.balance";
    private static final String OTHERS = "geoeconomy.balance.others";

    private BalanceCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("balance")
                .requires(Cmd.perm(USE))
                .executes(ctx -> self(ctx, plugin))
                .then(Commands.argument("player", StringArgumentType.word())
                        .requires(Cmd.perm(OTHERS))
                        .suggests(Cmd::suggestPlayers)
                        .executes(ctx -> other(ctx, plugin)))
                .build();
    }

    private static int self(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            plugin.messages().send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        show(plugin, player, player);
        return Command.SINGLE_SUCCESS;
    }

    private static int other(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        String name = StringArgumentType.getString(ctx, "player");
        OfflinePlayer target = Cmd.resolve(name);
        if (target == null) {
            plugin.messages().send(sender, "generic.unknown-player", Messages.p("player", name));
            return 0;
        }
        show(plugin, sender, target);
        return Command.SINGLE_SUCCESS;
    }

    private static void show(GeoEconomyPlugin plugin, CommandSender to, OfflinePlayer target) {
        Messages messages = plugin.messages();
        String shown = target.getName() != null ? target.getName() : target.getUniqueId().toString();
        Map<String, Long> held = plugin.ledger().balances(target.getUniqueId());
        if (held.isEmpty()) {
            messages.send(to, "balance.empty", Messages.p("player", shown));
            return;
        }
        messages.send(to, "balance.header", Messages.p("player", shown));
        for (Map.Entry<String, Long> entry : held.entrySet()) {
            Currency currency = plugin.ledger().currency(entry.getKey()).orElse(null);
            if (currency == null) {
                continue;
            }
            var worth = plugin.worthText(currency.id(), entry.getValue());
            if (worth.isPresent()) {
                messages.sendRaw(to, "balance.line-worth", Messages.p("name", currency.name()),
                        Messages.p("amount", plugin.format(currency.id(), entry.getValue())),
                        Messages.p("worth", worth.get()));
            } else {
                messages.sendRaw(to, "balance.line", Messages.p("name", currency.name()),
                        Messages.p("amount", plugin.format(currency.id(), entry.getValue())));
            }
        }
    }
}
