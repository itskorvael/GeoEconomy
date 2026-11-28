package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.shop.Shop;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/** {@code /shop} explains how to make one; {@code /shop list} lists yours. */
public final class ShopCommand {

    private ShopCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("shop")
                .requires(Cmd.perm("geoeconomy.shop.create"))
                .executes(ctx -> help(ctx, plugin))
                .then(Commands.literal("list").executes(ctx -> list(ctx, plugin)))
                .build();
    }

    private static int help(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        plugin.messages().send(sender, "shop.help-title");
        for (var line : plugin.messages().getList("shop.help")) {
            sender.sendMessage(line);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int list(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        List<Shop> mine = plugin.shops().ownedBy(player.getUniqueId());
        if (mine.isEmpty()) {
            messages.send(player, "shop.list-none");
            return Command.SINGLE_SUCCESS;
        }
        messages.send(player, "shop.list-header", Messages.p("count", mine.size()));
        for (Shop shop : mine) {
            String price = shop.type() == io.github.itskorvael.geoeconomy.shop.ShopType.BARTER
                    ? "for " + shop.payAmount() + " " + shop.payItem().getType().name().toLowerCase().replace('_', ' ')
                    : shop.prices().stream().map(p -> plugin.format(p.currency(), p.amount())).collect(java.util.stream.Collectors.joining(" or "));
            messages.sendRaw(player, "shop.list-line", Messages.p("amount", shop.amount()),
                    Messages.p("kind", shop.type().name().toLowerCase()),
                    Messages.p("item", shop.item().getType().name().toLowerCase().replace('_', ' ')),
                    Messages.p("price", price),
                    Messages.p("x", shop.signX()), Messages.p("y", shop.signY()), Messages.p("z", shop.signZ()),
                    Messages.p("world", shop.world()));
        }
        return Command.SINGLE_SUCCESS;
    }
}
