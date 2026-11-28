package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Everything you hold, one icon per currency. Click one for its details. */
public final class WalletMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;

    public WalletMenu(GeoEconomyPlugin plugin, Player viewer, int page) {
        super(plugin, viewer, 6, title(plugin, viewer, page));
        this.page = page;
    }

    private static Component title(GeoEconomyPlugin plugin, Player viewer, int page) {
        int held = plugin.ledger().balances(viewer.getUniqueId()).size();
        int pages = Math.max(1, (held + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.wallet-title", Messages.p("page", page + 1), Messages.p("pages", pages));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Map.Entry<String, Long>> held = new ArrayList<>(plugin.ledger().balances(viewer.getUniqueId()).entrySet());
        held.removeIf(e -> e.getValue() <= 0 || plugin.ledger().currency(e.getKey()).isEmpty());
        held.sort((x, y) -> {
            int byAmount = Long.compare(y.getValue(), x.getValue());
            return byAmount != 0 ? byAmount : plugin.nameOf(x.getKey()).toLowerCase(Locale.ROOT).compareTo(plugin.nameOf(y.getKey()).toLowerCase(Locale.ROOT));
        });
        int start = page * PER_PAGE;

        if (held.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.wallet-empty-name"), messages.getList("menu.wallet-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < held.size(); i++) {
            Map.Entry<String, Long> entry = held.get(start + i);
            Currency currency = plugin.ledger().currency(entry.getKey()).orElseThrow();
            set(i, item(currency, entry.getValue()), click -> new CurrencyMenu(plugin, viewer, currency.id(),
                    () -> new WalletMenu(plugin, viewer, page).open()).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new WalletMenu(plugin, viewer, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new HubMenu(plugin, viewer).open());
        if (start + PER_PAGE < held.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new WalletMenu(plugin, viewer, page + 1).open());
        }
    }

    private ItemStack item(Currency currency, long held) {
        Messages messages = plugin.messages();
        List<Component> lore = new ArrayList<>(messages.getList("menu.wallet-item-lore",
                Messages.p("amount", plugin.format(currency.id(), held)),
                Messages.p("share", share(held, currency.supply())),
                Messages.p("supply", plugin.format(currency.id(), currency.supply()))));
        plugin.worthText(currency.id(), held).ifPresent(worth ->
                lore.add(1, messages.get("menu.wallet-worth-line", Messages.p("worth", worth))));
        return Icons.item(Icons.forCurrency(plugin, currency.id()),
                messages.get("menu.wallet-item-name", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol())), lore);
    }

    /** Your part of the whole supply, as text such as {@code 0.4%}. */
    static String share(long held, long supply) {
        if (supply <= 0) {
            return "0%";
        }
        double percent = 100.0 * held / supply;
        return String.format(Locale.ROOT, percent >= 10 ? "%.0f%%" : percent >= 0.1 ? "%.1f%%" : "%.2f%%", percent);
    }
}
