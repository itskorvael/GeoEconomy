package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Pick one currency from a list (the ones you hold first). Used by the forms that ask for a currency. */
public final class CurrencyPickerMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final Predicate<Currency> filter;
    private final Consumer<String> chosen;
    private final Runnable back;
    private final int page;
    private final Component title;

    public CurrencyPickerMenu(GeoEconomyPlugin plugin, Player viewer, Component title, Predicate<Currency> filter, Consumer<String> chosen, Runnable back) {
        this(plugin, viewer, title, filter, chosen, back, 0);
    }

    private CurrencyPickerMenu(GeoEconomyPlugin plugin, Player viewer, Component title, Predicate<Currency> filter, Consumer<String> chosen, Runnable back, int page) {
        super(plugin, viewer, 6, title);
        this.title = title;
        this.filter = filter;
        this.chosen = chosen;
        this.back = back;
        this.page = page;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        var ledger = plugin.ledger();
        List<Currency> all = ledger.currencies().stream().filter(filter)
                .sorted(Comparator.comparingLong((Currency c) -> ledger.balance(viewer.getUniqueId(), c.id())).reversed().thenComparing(Currency::name)).toList();
        int start = page * PER_PAGE;
        if (all.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.pick-currency-none-name"), messages.getList("menu.pick-currency-none-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < all.size(); i++) {
            Currency currency = all.get(start + i);
            set(i, Icons.item(Icons.forCurrency(plugin, currency.id()),
                    messages.get("menu.wallet-item-name", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol())),
                    messages.getList("menu.pick-currency-lore", Messages.p("amount", plugin.format(currency.id(), ledger.balance(viewer.getUniqueId(), currency.id()))))),
                    click -> chosen.accept(currency.id()));
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new CurrencyPickerMenu(plugin, viewer, title, filter, chosen, back, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if (start + PER_PAGE < all.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new CurrencyPickerMenu(plugin, viewer, title, filter, chosen, back, page + 1).open());
        }
    }
}
