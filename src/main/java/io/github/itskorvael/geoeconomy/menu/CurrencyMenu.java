package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.command.CurrencyCommandAccess;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * One currency on one page: who issued it, how much exists and where it is, your own balance, its markets and its
 * public ledger. The issuer also gets shortcuts for the bank and the fee and tax settings.
 */
public final class CurrencyMenu extends Menu {

    private final String currencyId;
    private final Runnable back;

    public CurrencyMenu(GeoEconomyPlugin plugin, Player viewer, String currencyId, Runnable back) {
        super(plugin, viewer, 5, plugin.messages().get("menu.currency-title",
                Messages.p("name", plugin.nameOf(currencyId)),
                Messages.p("symbol", plugin.ledger().currency(currencyId).map(Currency::symbol).orElse("?"))));
        this.currencyId = currencyId;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Ledger ledger = plugin.ledger();
        Currency currency = ledger.currency(currencyId).orElse(null);
        if (currency == null) { // removed while the menu was open
            dismiss();
            return;
        }
        boolean issuer = currency.issuer().equals(viewer.getUniqueId());
        long held = ledger.balance(viewer.getUniqueId(), currencyId);

        List<Component> summary = new ArrayList<>(messages.getList("menu.currency-summary-lore",
                        Messages.p("issuer", GeoEconomyPlugin.playerName(currency.issuer())),
                        Messages.p("supply", plugin.format(currencyId, currency.supply())),
                        Messages.p("wallets", plugin.format(currencyId, ledger.inWallets(currencyId))),
                        Messages.p("pools", plugin.format(currencyId, ledger.inPools(currencyId))),
                        Messages.p("bank", plugin.format(currencyId, currency.bank())),
                        Messages.p("holders", ledger.holders(currencyId)),
                        Messages.p("fee", CurrencyCommandAccess.percent(currency.feeBps())),
                        Messages.p("tax", CurrencyCommandAccess.percent(currency.taxBps())),
                        Messages.c("bond", bondText(currency)),
                        Messages.p("control", Math.round(ledger.issuerControlPercent(currencyId)) + "%"),
                        Messages.p("founded", LocalDate.ofInstant(java.time.Instant.ofEpochMilli(currency.createdAt()), ZoneId.systemDefault()))));
        if (!currency.description().isEmpty()) {
            summary.add(0, messages.get("menu.currency-description", Messages.p("text", currency.description())));
        }
        String risk = plugin.riskNote(viewer.getUniqueId(), currencyId);
        if (!risk.isEmpty()) {
            summary.add(messages.get("menu.warn-line", Messages.p("list", risk)));
        }
        set(4, Icons.item(Icons.forCurrency(plugin, currencyId),
                messages.get("menu.currency-summary-name", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol())), summary));
        List<Component> yours = new ArrayList<>(messages.getList("menu.currency-yours-lore",
                Messages.p("amount", plugin.format(currencyId, held)),
                Messages.p("share", WalletMenu.share(held, currency.supply()))));
        plugin.worthText(currencyId, held).ifPresent(worth -> yours.add(1, messages.get("menu.wallet-worth-line", Messages.p("worth", worth))));
        set(10, Icons.item(Material.GOLD_INGOT, messages.get("menu.currency-yours-name"), yours));

        List<MarketPool> pools = ledger.poolsOf(currencyId);
        List<Component> markets = new ArrayList<>(messages.getList("menu.currency-markets-lore", Messages.p("count", pools.size())));
        for (int i = 0; i < Math.min(5, pools.size()); i++) {
            markets.add(messages.get("menu.currency-market-line", Messages.p("rate", MarketMenu.rate(plugin, pools.get(i), currencyId))));
        }
        set(12, Icons.item(Material.EMERALD, messages.get("menu.currency-markets-name"), markets), click -> {
            if (pools.isEmpty()) {
                messages.send(viewer, "menu.no-markets", Messages.p("name", currency.name()));
            } else {
                new MarketMenu(plugin, viewer, 0, currencyId).open();
            }
        });
        set(14, Icons.item(Material.WRITABLE_BOOK, messages.get("menu.currency-ledger-name"),
                messages.getList("menu.currency-ledger-lore", Messages.p("count", ledger.eventCount(currencyId)))),
                click -> new LedgerMenu(plugin, viewer, currencyId, 0, () -> new CurrencyMenu(plugin, viewer, currencyId, back).open()).open());
        if (plugin.settings().cash().enabled() && plugin.cash().needsAtm(viewer)) {
            set(22, Icons.item(Material.BARREL, messages.get("menu.currency-atm-name"), messages.getList("menu.currency-atm-lore")),
                    click -> new AtmFinderMenu(plugin, viewer, () -> new CurrencyMenu(plugin, viewer, currencyId, back).open()).open());
        } else if (plugin.settings().cash().enabled()) {
            set(22, Icons.item(Material.PAPER, messages.get("menu.currency-cash-name"), messages.getList("menu.currency-cash-lore")),
                    click -> new CashMenu(plugin, viewer, currencyId, () -> new CurrencyMenu(plugin, viewer, currencyId, back).open()).open());
        }
        set(16, Icons.item(Material.PAPER, messages.get("menu.currency-pay-name"), messages.getList("menu.currency-pay-lore")),
                click -> suggest("menu.click-pay", "/pay "));

        if (issuer) {
            List<Component> bankLore = new ArrayList<>(messages.getList("menu.currency-bank-lore", Messages.p("bank", plugin.format(currencyId, currency.bank()))));
            if (ledger.vestingOn()) {
                bankLore.add(1, messages.get("menu.currency-bank-allowance", Messages.p("available", plugin.format(currencyId, ledger.payoutAvailable(currencyId))),
                        Messages.p("perday", plugin.format(currencyId, ledger.payoutPerDay(currencyId)))));
            }
            set(28, Icons.item(Material.CHEST, messages.get("menu.currency-bank-name"), bankLore),
                    click -> suggest("menu.click-bank", "/currency bank " + currency.name() + " pay "));
            set(30, Icons.item(Material.COMPARATOR, messages.get("menu.currency-fee-name", Messages.p("fee", CurrencyCommandAccess.percent(currency.feeBps()))),
                    messages.getList("menu.currency-fee-lore")),
                    click -> suggest("menu.click-fee", "/currency set " + currency.name() + " fee "));
            set(32, Icons.item(Material.COMPARATOR, messages.get("menu.currency-tax-name", Messages.p("tax", CurrencyCommandAccess.percent(currency.taxBps()))),
                    messages.getList("menu.currency-tax-lore")),
                    click -> suggest("menu.click-tax", "/currency set " + currency.name() + " tax "));
            set(34, Icons.item(Material.COMPARATOR, messages.get("menu.currency-bond-name", Messages.c("bond", bondText(currency))),
                    messages.getList("menu.currency-bond-lore", Messages.p("days", plugin.settings().bonds().days()))),
                    click -> suggest("menu.click-bond", "/currency set " + currency.name() + " bond "));
        }
        if (issuer) {
            set(44, Icons.item(Icons.forCurrency(plugin, currencyId), messages.get("menu.currency-icon-name"), messages.getList("menu.currency-icon-lore")),
                    click -> new IconMenu(plugin, viewer, currencyId, () -> new CurrencyMenu(plugin, viewer, currencyId, back).open()).open());
        }
        set(40, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    /** The savings-bond rate as text, or "off" when the issuer has not turned bonds on. */
    private Component bondText(io.github.itskorvael.geoeconomy.ledger.Currency currency) {
        return currency.bondBps() > 0 ? Component.text(CurrencyCommandAccess.percent(currency.bondBps())) : plugin.messages().get("menu.bond-off");
    }

    /** Closes the menu and offers a clickable chat line that drops the start of a command into the chat box. */
    private void suggest(String messageKey, String command) {
        viewer.closeInventory();
        viewer.sendMessage(plugin.messages().prefixed(messageKey).clickEvent(ClickEvent.suggestCommand(command)));
    }
}
