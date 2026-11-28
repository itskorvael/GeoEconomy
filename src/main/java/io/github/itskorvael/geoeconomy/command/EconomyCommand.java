package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.menu.HubMenu;
import io.github.itskorvael.geoeconomy.menu.MarketMenu;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.entity.Player;

/** {@code /economy} opens the menu; {@code /market} opens it on the list of currencies. */
public final class EconomyCommand {

    private static final String PERMISSION = "geoeconomy.menu";

    private EconomyCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> hub(GeoEconomyPlugin plugin) {
        return Commands.literal("economy").requires(Cmd.perm(PERMISSION))
                .executes(ctx -> open(ctx, plugin, false)).build();
    }

    public static LiteralCommandNode<CommandSourceStack> market(GeoEconomyPlugin plugin) {
        return Commands.literal("market").requires(Cmd.perm(PERMISSION))
                .executes(ctx -> open(ctx, plugin, true)).build();
    }

    private static int open(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean market) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            plugin.messages().send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        if (market) {
            new MarketMenu(plugin, player, 0, null).open();
        } else {
            new HubMenu(plugin, player).open();
        }
        return Command.SINGLE_SUCCESS;
    }
}
