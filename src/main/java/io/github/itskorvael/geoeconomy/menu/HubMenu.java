package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The front page: your wallet, the lists of currencies and markets, and shortcuts for paying and founding a currency. */
public final class HubMenu extends Menu {

    public HubMenu(GeoEconomyPlugin plugin, Player viewer) {
        super(plugin, viewer, 4, plugin.messages().get("menu.hub-title"));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        set(10, Icons.item(Material.GOLD_INGOT, messages.get("menu.hub-wallet-name"), walletLore()),
                click -> new WalletMenu(plugin, viewer, 0).open());
        set(12, Icons.item(Material.BOOK, messages.get("menu.hub-currencies-name"),
                messages.getList("menu.hub-currencies-lore")), click -> new CurrenciesMenu(plugin, viewer, 0).open());
        set(14, Icons.item(Material.EMERALD, messages.get("menu.hub-market-name"),
                messages.getList("menu.hub-market-lore")), click -> new MarketMenu(plugin, viewer, 0, null).open());
        set(16, Icons.item(Material.PAPER, messages.get("menu.hub-pay-name"), messages.getList("menu.hub-pay-lore")),
                click -> prompt("menu.click-pay", "/pay "));
        set(19, Icons.item(Material.WRITABLE_BOOK, messages.get("menu.hub-loans-name"), messages.getList("menu.hub-loans-lore")),
                click -> new LoansMenu(plugin, viewer, 0).open());
        set(21, Icons.item(Material.LIME_DYE, messages.get("menu.hub-pools-name"), messages.getList("menu.hub-pools-lore")),
                click -> new MyPoolsMenu(plugin, viewer, 0).open());
        set(23, Icons.item(Material.CHEST, messages.get("menu.hub-shops-name"), messages.getList("menu.hub-shops-lore")),
                click -> new MyShopsMenu(plugin, viewer, 0).open());
        int waiting = plugin.requests().incoming(viewer.getUniqueId(), System.currentTimeMillis()).size();
        set(28, Icons.item(Material.GOLD_INGOT, messages.get("menu.hub-requests-name"), messages.getList("menu.hub-requests-lore", Messages.p("count", waiting))),
                click -> new RequestsMenu(plugin, viewer, false, 0).open());
        set(30, Icons.item(Material.BARREL, messages.get("menu.hub-atms-name"), messages.getList("menu.hub-atms-lore", Messages.p("count", plugin.atms().all().size()))),
                click -> new AtmFinderMenu(plugin, viewer, () -> new HubMenu(plugin, viewer).open()).open());
        List<Component> createLore = new ArrayList<>(messages.getList("menu.hub-create-lore"));
        var founding = plugin.founding();
        var price = founding.cost("ABCDE");
        if (price.deposit() > 0) {
            createLore.add(messages.get("menu.hub-create-cost", Messages.p("total", price.deposit()), Messages.p("item", founding.itemName()),
                    Messages.p("deposit", price.deposit())));
        }
        set(25, Icons.item(Material.NETHER_STAR, messages.get("menu.hub-create-name"), createLore),
                click -> prompt("menu.click-create", "/currency create "));
    }

    private List<Component> walletLore() {
        Messages messages = plugin.messages();
        List<Component> lore = new ArrayList<>();
        Map<String, Long> held = plugin.ledger().balances(viewer.getUniqueId());
        if (held.isEmpty()) {
            lore.add(messages.get("menu.hub-wallet-empty"));
        }
        for (Map.Entry<String, Long> entry : held.entrySet()) {
            Currency currency = plugin.ledger().currency(entry.getKey()).orElse(null);
            if (currency == null) {
                continue;
            }
            var worth = plugin.worthText(currency.id(), entry.getValue());
            lore.add(worth.isPresent()
                    ? messages.get("menu.hub-wallet-line-worth", Messages.p("name", currency.name()),
                            Messages.p("amount", plugin.format(currency.id(), entry.getValue())), Messages.p("worth", worth.get()))
                    : messages.get("menu.hub-wallet-line", Messages.p("name", currency.name()),
                            Messages.p("amount", plugin.format(currency.id(), entry.getValue()))));
        }
        lore.add(messages.get("menu.hub-wallet-hint"));
        return lore;
    }

    /** Closes the menu and offers a clickable chat line that drops the start of a command into the chat box. */
    private void prompt(String messageKey, String command) {
        viewer.closeInventory();
        viewer.sendMessage(plugin.messages().prefixed(messageKey).clickEvent(ClickEvent.suggestCommand(command)));
    }
}
