package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Comparator;
import java.util.List;

/** Every currency, most-held first. Click one to see its markets. */
public final class CurrenciesMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;

    public CurrenciesMenu(GeoEconomyPlugin plugin, Player viewer, int page) {
        super(plugin, viewer, 6, title(plugin, page));
        this.page = page;
    }

    private static Component title(GeoEconomyPlugin plugin, int page) {
        int pages = Math.max(1, (plugin.ledger().currencies().size() + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.currencies-title", Messages.p("page", page + 1), Messages.p("pages", pages));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Ledger ledger = plugin.ledger();
        List<Currency> all = ledger.currencies().stream()
                .sorted(Comparator.comparingInt((Currency c) -> ledger.holders(c.id())).reversed().thenComparing(Currency::name))
                .toList();
        int start = page * PER_PAGE;

        if (all.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.currencies-empty-name"),
                    messages.getList("menu.currencies-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < all.size(); i++) {
            Currency currency = all.get(start + i);
            set(i, item(currency), click -> new CurrencyMenu(plugin, viewer, currency.id(),
                    () -> new CurrenciesMenu(plugin, viewer, page).open()).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new CurrenciesMenu(plugin, viewer, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new HubMenu(plugin, viewer).open());
        if (start + PER_PAGE < all.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new CurrenciesMenu(plugin, viewer, page + 1).open());
        }
    }

    private ItemStack item(Currency currency) {
        Messages messages = plugin.messages();
        Ledger ledger = plugin.ledger();
        long held = ledger.balance(viewer.getUniqueId(), currency.id());
        var worth = plugin.worthText(currency.id(), held);
        return Icons.item(Icons.forCurrency(plugin, currency.id()),
                messages.get("menu.currencies-item-name", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol())),
                withDescription(currency, messages.getList("menu.currencies-item-lore",
                        Messages.p("issuer", GeoEconomyPlugin.playerName(currency.issuer())),
                        Messages.p("supply", plugin.format(currency.id(), currency.supply())),
                        Messages.p("bank", plugin.format(currency.id(), currency.bank())),
                        Messages.p("fee", io.github.itskorvael.geoeconomy.command.CurrencyCommandAccess.percent(currency.feeBps())),
                        Messages.p("tax", io.github.itskorvael.geoeconomy.command.CurrencyCommandAccess.percent(currency.taxBps())),
                        Messages.p("holders", ledger.holders(currency.id())),
                        Messages.p("markets", ledger.poolsOf(currency.id()).size()),
                        Messages.p("amount", plugin.format(currency.id(), held) + worth.map(w -> " (about " + w + ")").orElse("")))));
    }

    private List<Component> withDescription(Currency currency, List<Component> lore) {
        if (currency.description().isEmpty()) {
            return lore;
        }
        List<Component> out = new java.util.ArrayList<>(lore);
        out.add(0, plugin.messages().get("menu.currency-description", Messages.p("text", currency.description())));
        return out;
    }
}
