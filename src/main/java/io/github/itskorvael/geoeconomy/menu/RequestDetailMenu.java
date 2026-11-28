package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.request.RequestReport;
import io.github.itskorvael.geoeconomy.request.RequestService;
import io.github.itskorvael.geoeconomy.util.TimeFormat;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** One payment request: pay or decline it if it was sent to you, take it back if you sent it. */
public final class RequestDetailMenu extends Menu {

    private final long id;
    private final boolean outgoing;

    public RequestDetailMenu(GeoEconomyPlugin plugin, Player viewer, long id, boolean outgoing) {
        super(plugin, viewer, 3, plugin.messages().get("menu.req-detail-title"));
        this.id = id;
        this.outgoing = outgoing;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        long now = System.currentTimeMillis();
        var service = plugin.requests();
        RequestService.Request request = (outgoing ? service.outgoing(viewer.getUniqueId(), now) : service.incoming(viewer.getUniqueId(), now)).stream()
                .filter(r -> r.id() == id).findFirst().orElse(null);
        if (request == null) { // answered, expired or cancelled while the screen was open
            set(13, Icons.item(Material.BARRIER, messages.get("menu.req-gone-name"), messages.getList("menu.req-gone-lore")));
            set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new RequestsMenu(plugin, viewer, outgoing, 0).open());
            return;
        }
        var other = outgoing ? request.payer() : request.requester();
        String amount = plugin.format(request.currency(), request.amount());
        List<Component> lore = new ArrayList<>(messages.getList("menu.req-item-lore", Messages.p("currency", plugin.nameOf(request.currency())),
                Messages.p("left", TimeFormat.format(request.expiresAt() - now)), Messages.p("id", request.id())));
        if (!request.note().isEmpty()) {
            lore.add(0, messages.get("menu.req-item-note", Messages.p("note", request.note())));
        }
        set(4, Icons.head(other, messages.get(outgoing ? "menu.req-item-out" : "menu.req-item-in", Messages.p("player", GeoEconomyPlugin.playerName(other)),
                Messages.p("amount", amount)), lore));
        Runnable home = () -> new RequestsMenu(plugin, viewer, outgoing, 0).open();
        if (outgoing) {
            set(13, Icons.item(Material.RED_CONCRETE, messages.get("menu.req-cancel-name"), messages.getList("menu.req-cancel-lore")), click -> {
                RequestReport.answer(plugin, viewer, RequestReport.Action.CANCEL, id);
                home.run();
            });
        } else {
            boolean enough = plugin.ledger().balance(viewer.getUniqueId(), request.currency()) >= request.amount();
            if (enough) {
                set(11, Icons.item(Material.LIME_CONCRETE, messages.get("menu.req-pay-name", Messages.p("amount", amount)), messages.getList("menu.req-pay-lore")), click -> {
                    RequestReport.answer(plugin, viewer, RequestReport.Action.ACCEPT, id);
                    home.run();
                });
            } else {
                set(11, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.req-pay-short", Messages.p("amount", amount)),
                        List.of(messages.get("menu.req-pay-short-lore", Messages.p("held", plugin.format(request.currency(), plugin.ledger().balance(viewer.getUniqueId(), request.currency())))))));
            }
            set(15, Icons.item(Material.RED_CONCRETE, messages.get("menu.req-decline-name"), messages.getList("menu.req-decline-lore")), click -> {
                RequestReport.answer(plugin, viewer, RequestReport.Action.DECLINE, id);
                home.run();
            });
        }
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> home.run());
    }
}
