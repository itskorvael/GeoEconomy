package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.LedgerEvent;
import io.github.itskorvael.geoeconomy.util.TimeFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/** A currency's public ledger, newest first: what its issuer has done and the big moves. */
public final class LedgerMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final String currencyId;
    private final int page;
    private final Runnable back;

    public LedgerMenu(GeoEconomyPlugin plugin, Player viewer, String currencyId, int page, Runnable back) {
        super(plugin, viewer, 6, title(plugin, currencyId, page));
        this.currencyId = currencyId;
        this.page = page;
        this.back = back;
    }

    private static Component title(GeoEconomyPlugin plugin, String currencyId, int page) {
        int pages = Math.max(1, (plugin.ledger().eventCount(currencyId) + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.ledger-title", Messages.p("name", plugin.nameOf(currencyId)),
                Messages.p("page", page + 1), Messages.p("pages", pages));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        int total = plugin.ledger().eventCount(currencyId);
        if (total == 0) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.ledger-empty-name"), messages.getList("menu.ledger-empty-lore")));
        }
        long now = System.currentTimeMillis();
        List<LedgerEvent> events = plugin.ledger().events(currencyId, PER_PAGE, page * PER_PAGE);
        for (int i = 0; i < events.size(); i++) {
            set(i, item(events.get(i), now));
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new LedgerMenu(plugin, viewer, currencyId, page - 1, back).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if ((page + 1) * PER_PAGE < total) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new LedgerMenu(plugin, viewer, currencyId, page + 1, back).open());
        }
    }

    private ItemStack item(LedgerEvent event, long now) {
        Messages messages = plugin.messages();
        Component text = messages.get("ledger.events." + event.type(),
                Messages.p("actor", who(event.actor())), Messages.p("target", who(event.target())),
                Messages.p("amount", plugin.format(currencyId, event.amount())),
                Messages.p("note", event.note() == null ? "" : event.note()))
                .decoration(TextDecoration.ITALIC, false);
        return Icons.item(icon(event.type()), text, List.of(messages.get("menu.ledger-age", Messages.p("age", TimeFormat.format(now - event.timestamp())))));
    }

    private static Material icon(String type) {
        return switch (type) {
            case "CREATE" -> Material.NETHER_STAR;
            case "BANK_PAY", "STAFF_GIVE" -> Material.GOLD_INGOT;
            case "BANK_DEPOSIT", "STAFF_TAKE", "FEE" -> Material.HOPPER;
            case "SETTING" -> Material.COMPARATOR;
            case "POOL_OPEN", "LIQ_ADD" -> Material.LIME_DYE;
            case "POOL_CLOSED", "LIQ_REMOVE" -> Material.RED_DYE;
            case "LOAN_DEFAULT" -> Material.SKELETON_SKULL;
            case "BIG_PAY" -> Material.PAPER;
            case "BIG_SALE" -> Material.CHEST;
            case "BIG_TRADE" -> Material.EMERALD;
            case "MINT", "BURN" -> Material.REDSTONE;
            default -> Material.PAPER;
        };
    }

    /** A ledger actor or target: a player UUID, "staff:Name", "vault", or empty. */
    private static String who(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        try {
            return GeoEconomyPlugin.playerName(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return value;
        }
    }
}
