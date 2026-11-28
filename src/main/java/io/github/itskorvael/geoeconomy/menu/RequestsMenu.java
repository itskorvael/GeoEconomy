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

/**
 * Payment requests: the ones other people sent you (click one to pay or decline) and the ones you sent (click one to take it back),
 * and a button to ask someone for money: pick the player, the currency and the amount.
 */
public final class RequestsMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final boolean outgoing;
    private final int page;

    public RequestsMenu(GeoEconomyPlugin plugin, Player viewer, boolean outgoing, int page) {
        super(plugin, viewer, 6, plugin.messages().get(outgoing ? "menu.req-title-out" : "menu.req-title-in"));
        this.outgoing = outgoing;
        this.page = page;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        if (!plugin.requests().enabled()) {
            messages.send(viewer, "request.disabled");
            dismiss();
            return;
        }
        long now = System.currentTimeMillis();
        var service = plugin.requests();
        List<RequestService.Request> incoming = service.incoming(viewer.getUniqueId(), now);
        List<RequestService.Request> sent = service.outgoing(viewer.getUniqueId(), now);
        List<RequestService.Request> shown = outgoing ? sent : incoming;
        int start = page * PER_PAGE;
        if (shown.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get(outgoing ? "menu.req-empty-out-name" : "menu.req-empty-in-name"),
                    messages.getList(outgoing ? "menu.req-empty-out-lore" : "menu.req-empty-in-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < shown.size(); i++) {
            RequestService.Request r = shown.get(start + i);
            var other = outgoing ? r.payer() : r.requester();
            List<Component> lore = new ArrayList<>(messages.getList("menu.req-item-lore", Messages.p("currency", plugin.nameOf(r.currency())),
                    Messages.p("left", TimeFormat.format(r.expiresAt() - now)), Messages.p("id", r.id())));
            if (!r.note().isEmpty()) {
                lore.add(0, messages.get("menu.req-item-note", Messages.p("note", r.note())));
            }
            set(i, Icons.head(other, messages.get(outgoing ? "menu.req-item-out" : "menu.req-item-in", Messages.p("player", GeoEconomyPlugin.playerName(other)),
                            Messages.p("amount", plugin.format(r.currency(), r.amount()))), lore),
                    click -> new RequestDetailMenu(plugin, viewer, r.id(), outgoing).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new RequestsMenu(plugin, viewer, outgoing, page - 1).open());
        }
        set(46, Icons.item(Material.LIME_DYE, messages.get("menu.req-tab-in", Messages.p("count", incoming.size())), messages.getList("menu.req-tab-in-lore")),
                click -> new RequestsMenu(plugin, viewer, false, 0).open());
        set(47, Icons.item(Material.YELLOW_DYE, messages.get("menu.req-tab-out", Messages.p("count", sent.size())), messages.getList("menu.req-tab-out-lore")),
                click -> new RequestsMenu(plugin, viewer, true, 0).open());
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new HubMenu(plugin, viewer).open());
        set(51, Icons.item(Material.GOLD_INGOT, messages.get("menu.req-new-name"), messages.getList("menu.req-new-lore")), click -> ask());
        if (start + PER_PAGE < shown.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new RequestsMenu(plugin, viewer, outgoing, page + 1).open());
        }
    }

    /** Pick who to ask, then which currency, then how much. */
    private void ask() {
        Messages messages = plugin.messages();
        Runnable home = () -> new RequestsMenu(plugin, viewer, outgoing, page).open();
        new PlayerPickerMenu(plugin, viewer, messages.get("menu.req-pick-player"), target -> {
            String name = GeoEconomyPlugin.playerName(target);
            Runnable again = () -> ask();
            new CurrencyPickerMenu(plugin, viewer, messages.get("menu.req-pick-currency", Messages.p("player", name)), currency -> true, currency -> {
                long min = Math.max(1, plugin.settings().pay().minAmount());
                new StepperMenu(plugin, viewer, messages.get("menu.req-pick-amount", Messages.p("player", name), Messages.p("currency", plugin.nameOf(currency))),
                        currency, Math.max(100, min), min, 10_000_000_00L,
                        value -> List.of(messages.get("menu.req-step-detail", Messages.p("player", name))),
                        amount -> {
                            if (RequestReport.ask(plugin, viewer, target, name, currency, amount, "")) {
                                new RequestsMenu(plugin, viewer, true, 0).open();
                            } else {
                                home.run();
                            }
                        }, again).open();
            }, again).open();
        }, home).open();
    }
}
