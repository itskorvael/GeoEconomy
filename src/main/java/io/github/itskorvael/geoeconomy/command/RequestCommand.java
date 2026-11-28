package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.request.RequestReport;
import io.github.itskorvael.geoeconomy.request.RequestService;
import io.github.itskorvael.geoeconomy.util.TimeFormat;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * <pre>
 *   /request &lt;player&gt; &lt;amount&gt; [currency] [note]   ask someone to pay you
 *   /request list                                  what is waiting for you and what you asked
 *   /request accept|decline &lt;id&gt;                    answer a request
 *   /request cancel &lt;id&gt;                            take back one of yours
 * </pre>
 */
public final class RequestCommand {

    private RequestCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("request")
                .requires(Cmd.perm("geoeconomy.request"))
                .executes(ctx -> menu(ctx, plugin))
                .then(Commands.literal("list").executes(ctx -> list(ctx, plugin)))
                .then(Commands.literal("accept").then(Commands.argument("id", LongArgumentType.longArg(1))
                        .suggests((ctx, b) -> suggestIds(plugin, ctx, b, true))
                        .executes(ctx -> answer(ctx, plugin, "accept"))))
                .then(Commands.literal("decline").then(Commands.argument("id", LongArgumentType.longArg(1))
                        .suggests((ctx, b) -> suggestIds(plugin, ctx, b, true))
                        .executes(ctx -> answer(ctx, plugin, "decline"))))
                .then(Commands.literal("cancel").then(Commands.argument("id", LongArgumentType.longArg(1))
                        .suggests((ctx, b) -> suggestIds(plugin, ctx, b, false))
                        .executes(ctx -> answer(ctx, plugin, "cancel"))))
                .then(Commands.argument("player", StringArgumentType.word()).suggests(Cmd::suggestPlayers)
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                .executes(ctx -> ask(ctx, plugin, null, ""))
                                .then(Commands.argument("currency", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .executes(ctx -> ask(ctx, plugin, StringArgumentType.getString(ctx, "currency"), ""))
                                        .then(Commands.argument("note", StringArgumentType.greedyString())                                                .executes(ctx -> ask(ctx, plugin, StringArgumentType.getString(ctx, "currency"),
                                                        StringArgumentType.getString(ctx, "note")))))))
                .build();
    }

    /** The ids of the requests someone sent you ({@code incoming}) or that you sent. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestIds(
            GeoEconomyPlugin plugin, CommandContext<CommandSourceStack> ctx, com.mojang.brigadier.suggestion.SuggestionsBuilder builder, boolean incoming) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            return builder.buildFuture();
        }
        long now = System.currentTimeMillis();
        List<RequestService.Request> pending = incoming ? plugin.requests().incoming(player.getUniqueId(), now)
                : plugin.requests().outgoing(player.getUniqueId(), now);
        return Cmd.suggestIds(builder, pending.stream().map(RequestService.Request::id).toList());
    }

    private static int menu(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            plugin.messages().send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        new io.github.itskorvael.geoeconomy.menu.RequestsMenu(plugin, player, false, 0).open();
        return Command.SINGLE_SUCCESS;
    }

    private static int ask(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, String currencyName, String note) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        String targetName = StringArgumentType.getString(ctx, "player");
        OfflinePlayer target = Cmd.resolve(targetName);
        if (target == null) {
            messages.send(player, "generic.unknown-player", Messages.p("player", targetName));
            return 0;
        }
        String currency;
        if (currencyName != null) {
            var resolved = plugin.ledger().resolve(currencyName);
            if (resolved.isEmpty()) {
                messages.send(player, "generic.unknown-currency", Messages.p("currency", currencyName));
                return 0;
            }
            currency = resolved.get();
        } else {
            var held = plugin.ledger().balances(player.getUniqueId());
            if (held.size() != 1) {
                messages.send(player, "request.which-currency");
                return 0;
            }
            currency = held.keySet().iterator().next();
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        String name = target.getName() != null ? target.getName() : targetName;
        return RequestReport.ask(plugin, player, target.getUniqueId(), name, currency, amount, note) ? Command.SINGLE_SUCCESS : 0;
    }

    /** Tells the payer, with buttons. */
    public static void announce(GeoEconomyPlugin plugin, Player payer, RequestService.Request request) {
        Messages messages = plugin.messages();
        Component line = messages.prefixed("request.incoming", Messages.p("player", GeoEconomyPlugin.playerName(request.requester())),
                        Messages.p("amount", plugin.format(request.currency(), request.amount())), Messages.p("id", request.id()),
                        Messages.p("note", request.note().isEmpty() ? "" : " (" + request.note() + ")"))
                .append(messages.get("request.button-pay").clickEvent(ClickEvent.runCommand("/request accept " + request.id())))
                .append(messages.get("request.button-decline").clickEvent(ClickEvent.runCommand("/request decline " + request.id())));
        payer.sendMessage(line);
    }

    private static int list(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        long now = System.currentTimeMillis();
        List<RequestService.Request> incoming = plugin.requests().incoming(player.getUniqueId(), now);
        List<RequestService.Request> outgoing = plugin.requests().outgoing(player.getUniqueId(), now);
        if (incoming.isEmpty() && outgoing.isEmpty()) {
            messages.send(player, "request.none");
            return Command.SINGLE_SUCCESS;
        }
        if (!incoming.isEmpty()) {
            messages.send(player, "request.list-incoming");
            for (var r : incoming) {
                player.sendMessage(messages.get("request.line-incoming", Messages.p("id", r.id()), Messages.p("player", GeoEconomyPlugin.playerName(r.requester())),
                                Messages.p("amount", plugin.format(r.currency(), r.amount())), Messages.p("left", TimeFormat.format(r.expiresAt() - now)),
                                Messages.p("note", r.note().isEmpty() ? "" : " (" + r.note() + ")"))
                        .append(messages.get("request.button-pay").clickEvent(ClickEvent.runCommand("/request accept " + r.id())))
                        .append(messages.get("request.button-decline").clickEvent(ClickEvent.runCommand("/request decline " + r.id()))));
            }
        }
        if (!outgoing.isEmpty()) {
            messages.send(player, "request.list-outgoing");
            for (var r : outgoing) {
                player.sendMessage(messages.get("request.line-outgoing", Messages.p("id", r.id()), Messages.p("player", GeoEconomyPlugin.playerName(r.payer())),
                                Messages.p("amount", plugin.format(r.currency(), r.amount())), Messages.p("left", TimeFormat.format(r.expiresAt() - now)))
                        .append(messages.get("request.button-cancel").clickEvent(ClickEvent.runCommand("/request cancel " + r.id()))));
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int answer(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, String action) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        long id = LongArgumentType.getLong(ctx, "id");
        RequestReport.Action what = switch (action) {
            case "accept" -> RequestReport.Action.ACCEPT;
            case "decline" -> RequestReport.Action.DECLINE;
            default -> RequestReport.Action.CANCEL;
        };
        return RequestReport.answer(plugin, player, what, id) ? Command.SINGLE_SUCCESS : 0;
    }
}
