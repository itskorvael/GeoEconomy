package io.github.itskorvael.geoeconomy.request;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.command.RequestCommand;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

/** What asking for, paying, declining and cancelling a payment request tells people. Shared by the commands and the menus so they never disagree. */
public final class RequestReport {

    public enum Action { ACCEPT, DECLINE, CANCEL }

    private RequestReport() {
    }

    /** {@code asker} asks {@code target} for money. True if the request was made. */
    public static boolean ask(GeoEconomyPlugin plugin, Player asker, UUID target, String targetName, String currency, long amount, String note) {
        Messages messages = plugin.messages();
        var created = plugin.requests().create(asker.getUniqueId(), target, currency, Math.max(amount, 0), note, System.currentTimeMillis());
        switch (created.result()) {
            case OK -> {
                var request = created.request();
                messages.send(asker, "request.sent", Messages.p("player", targetName), Messages.p("amount", plugin.format(currency, amount)),
                        Messages.p("id", request.id()));
                Player online = Bukkit.getPlayer(target);
                if (online != null) {
                    RequestCommand.announce(plugin, online, request);
                }
                return true;
            }
            case DISABLED -> messages.send(asker, "request.disabled");
            case SELF -> messages.send(asker, "request.self");
            case TOO_MANY -> messages.send(asker, "request.too-many");
            case BAD_AMOUNT -> messages.send(asker, "pay.too-small", Messages.p("min", plugin.format(currency, Math.max(1, plugin.settings().pay().minAmount()))));
            default -> messages.send(asker, "generic.unknown-currency", Messages.p("currency", plugin.nameOf(currency)));
        }
        return false;
    }

    /** The payer accepts or declines, or the requester cancels. True if it went through. */
    public static boolean answer(GeoEconomyPlugin plugin, Player player, Action action, long id) {
        Messages messages = plugin.messages();
        var service = plugin.requests();
        long now = System.currentTimeMillis();
        var request = service.incoming(player.getUniqueId(), now).stream().filter(r -> r.id() == id).findFirst()
                .orElseGet(() -> service.outgoing(player.getUniqueId(), now).stream().filter(r -> r.id() == id).findFirst().orElse(null));
        RequestService.Result result = switch (action) {
            case ACCEPT -> service.accept(player.getUniqueId(), id, now);
            case DECLINE -> service.decline(player.getUniqueId(), id);
            case CANCEL -> service.cancel(player.getUniqueId(), id);
        };
        switch (result) {
            case OK -> {
                String amount = plugin.format(request.currency(), request.amount());
                switch (action) {
                    case ACCEPT -> {
                        messages.send(player, "request.paid", Messages.p("player", GeoEconomyPlugin.playerName(request.requester())), Messages.p("amount", amount));
                        Player asker = Bukkit.getPlayer(request.requester());
                        if (asker != null) {
                            messages.send(asker, "request.paid-to-you", Messages.p("player", player.getName()), Messages.p("amount", amount));
                        }
                    }
                    case DECLINE -> {
                        messages.send(player, "request.declined", Messages.p("id", id));
                        Player asker = Bukkit.getPlayer(request.requester());
                        if (asker != null) {
                            messages.send(asker, "request.declined-to-you", Messages.p("player", player.getName()), Messages.p("amount", amount));
                        }
                    }
                    case CANCEL -> messages.send(player, "request.cancelled", Messages.p("id", id));
                }
                return true;
            }
            case INSUFFICIENT -> messages.send(player, "pay.insufficient", Messages.p("amount", plugin.format(request.currency(), request.amount())));
            case EXPIRED -> messages.send(player, "request.expired");
            case NOT_YOURS, NOT_FOUND -> messages.send(player, "request.not-found", Messages.p("id", id));
            default -> messages.send(player, "generic.bad-amount");
        }
        return false;
    }
}
