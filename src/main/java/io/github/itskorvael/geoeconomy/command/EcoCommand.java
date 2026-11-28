package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;

/**
 * <pre>
 *   /eco give &lt;player&gt; &lt;amount&gt; &lt;currency&gt;   from that currency's bank to the player
 *   /eco take &lt;player&gt; &lt;amount&gt; &lt;currency&gt;   from the player back into the bank
 *   /eco delete &lt;currency&gt; [confirm]   remove a currency for good (shows what it destroys first)
 *   /eco reload
 * </pre>
 * Staff only. No currency is ever created or destroyed: the units always come from or go to the
 * currency's own bank. Every change is written to the audit log.
 */
public final class EcoCommand {

    private enum Op { GIVE, TAKE }

    private EcoCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("eco")
                .requires(Cmd.perm("geoeconomy.admin"))
                .then(op("give", Op.GIVE, plugin))
                .then(op("take", Op.TAKE, plugin))
                .then(Commands.literal("delete")
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .executes(ctx -> delete(ctx, plugin, false))
                                .then(Commands.literal("confirm").executes(ctx -> delete(ctx, plugin, true)))))
                .then(Commands.literal("notes")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(Cmd::suggestPlayers)
                                .executes(ctx -> notes(ctx, plugin))))
                .then(Commands.literal("backup").executes(ctx -> {
                    CommandSender sender = ctx.getSource().getSender();
                    plugin.messages().send(sender, "eco.backup-start");
                    plugin.backupNow("manual").whenComplete((path, error) -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                        if (error == null) {
                            plugin.messages().send(sender, "eco.backup-done", Messages.p("file", path.getFileName().toString()));
                        } else {
                            plugin.messages().send(sender, "eco.backup-failed", Messages.p("error", String.valueOf(error.getMessage())));
                        }
                    }));
                    return Command.SINGLE_SUCCESS;
                }))
                .then(Commands.literal("reload").executes(ctx -> reload(ctx, plugin)))
                .build();
    }

    /** Staff: a player's recent banknotes and bonds, made and cashed (cash is private to everyone else). */
    private static int notes(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        String name = StringArgumentType.getString(ctx, "player");
        OfflinePlayer target = Cmd.resolve(name);
        if (target == null) {
            messages.send(sender, "generic.unknown-player", Messages.p("player", name));
            return 0;
        }
        var history = plugin.cash().historyOf(target.getUniqueId(), 8);
        if (history.isEmpty()) {
            messages.send(sender, "eco.notes-none", Messages.p("player", name));
            return Command.SINGLE_SUCCESS;
        }
        messages.send(sender, "eco.notes-header", Messages.p("player", name));
        long now = System.currentTimeMillis();
        for (var h : history) {
            boolean made = h.issuer().equals(target.getUniqueId().toString());
            messages.sendRaw(sender, "eco.notes-line", Messages.p("age", io.github.itskorvael.geoeconomy.util.TimeFormat.format(now - h.createdAt())),
                    Messages.p("kind", h.bond() ? "bond" : "note"), Messages.p("amount", plugin.format(h.currency(), h.amount())),
                    Messages.p("what", made ? "made by them" : "cashed by them"),
                    Messages.p("state", h.redeemedBy().isEmpty() ? "unspent" : "spent by " + GeoEconomyPlugin.playerName(java.util.UUID.fromString(h.redeemedBy()))),
                    Messages.p("serial", h.id().substring(0, 8)));
        }
        return Command.SINGLE_SUCCESS;
    }

    private static ArgumentBuilder<CommandSourceStack, ?> op(String literal, Op op, GeoEconomyPlugin plugin) {
        return Commands.literal(literal)
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests(Cmd::suggestPlayers)
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                .then(Commands.argument("currency", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .executes(ctx -> run(ctx, plugin, op)))));
    }

    private static int run(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, Op op) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        String name = StringArgumentType.getString(ctx, "player");
        OfflinePlayer target = Cmd.resolve(name);
        if (target == null) {
            messages.send(sender, "generic.unknown-player", Messages.p("player", name));
            return 0;
        }
        String currencyName = StringArgumentType.getString(ctx, "currency");
        var currency = plugin.ledger().resolve(currencyName);
        if (currency.isEmpty()) {
            messages.send(sender, "generic.unknown-currency", Messages.p("currency", currencyName));
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        if (amount <= 0) {
            messages.send(sender, "generic.bad-amount");
            return 0;
        }

        Ledger.BankResult result = op == Op.GIVE
                ? plugin.ledger().staffGive(sender.getName(), currency.get(), target.getUniqueId(), amount)
                : plugin.ledger().staffTake(sender.getName(), currency.get(), target.getUniqueId(), amount);
        String shown = plugin.format(currency.get(), amount);
        String who = target.getName() != null ? target.getName() : name;
        switch (result) {
            case OK -> {
                messages.send(sender, op == Op.GIVE ? "eco.gave" : "eco.took", Messages.p("player", who), Messages.p("amount", shown));
                return Command.SINGLE_SUCCESS;
            }
            case INSUFFICIENT -> messages.send(sender, op == Op.GIVE ? "eco.bank-empty" : "eco.take-failed",
                    Messages.p("player", who), Messages.p("currency", plugin.nameOf(currency.get())));
            default -> messages.send(sender, "generic.bad-amount");
        }
        return 0;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean confirmed) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        String input = StringArgumentType.getString(ctx, "currency");
        var id = plugin.ledger().resolve(input);
        if (id.isEmpty()) {
            messages.send(sender, "generic.unknown-currency", Messages.p("currency", input));
            return 0;
        }
        var preview = plugin.ledger().removalPreview(id.get()).orElseThrow();
        if (!confirmed) {
            messages.send(sender, "eco.delete-preview", Messages.p("name", preview.name()), Messages.p("symbol", preview.symbol()),
                    Messages.p("supply", plugin.format(id.get(), preview.supply())), Messages.p("wallets", plugin.format(id.get(), preview.inWallets())),
                    Messages.p("holders", preview.holders()), Messages.p("bank", plugin.format(id.get(), preview.bank())),
                    Messages.p("pools", preview.pools()), Messages.p("shops", plugin.shops().pricedIn(id.get())));
            messages.send(sender, "eco.delete-hint", Messages.p("name", preview.name()));
            return Command.SINGLE_SUCCESS;
        }
        var done = plugin.deleteCurrency(sender.getName(), id.get());
        if (done.isEmpty()) {
            messages.send(sender, "generic.unknown-currency", Messages.p("currency", input));
            return 0;
        }
        var result = done.get();
        messages.send(sender, "eco.deleted", Messages.p("name", preview.name()), Messages.p("pools", preview.pools()),
                Messages.p("closed", result.shops().closed()), Messages.p("repriced", result.shops().repriced()),
                Messages.p("loans", result.loans()));
        if (result.vaultCleared()) {
            messages.send(sender, "eco.deleted-vault");
        }
        plugin.getServer().broadcast(messages.prefixed("eco.deleted-announce", Messages.p("name", preview.name()), Messages.p("symbol", preview.symbol())));
        return Command.SINGLE_SUCCESS;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        plugin.loadSettings();
        plugin.messages().send(sender, "generic.reloaded");
        for (String warning : plugin.lastWarnings()) {
            plugin.messages().sendRaw(sender, "generic.config-warning", Messages.p("warning", warning));
        }
        return Command.SINGLE_SUCCESS;
    }
}
