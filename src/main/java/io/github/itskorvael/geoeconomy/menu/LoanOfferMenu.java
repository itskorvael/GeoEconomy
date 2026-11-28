package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.command.CurrencyCommandAccess;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.loan.LoanReport;
import io.github.itskorvael.geoeconomy.loan.LoanView;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Offer a loan from a menu instead of typing {@code /loan offer}. One screen holds every term: the currency and amount you lend, the
 * interest, how many days, who may take it (anyone or one player) and optional collateral. Click a term to change it, then click
 * the book to make the offer.
 */
public final class LoanOfferMenu extends Menu {

    private static final int[] INTEREST_STEPS = {0, 100, 200, 300, 500, 750, 1000, 1500, 2000, 2500, 3000, 5000, 7500, 10000};
    private static final int[] DAY_STEPS = {1, 2, 3, 5, 7, 10, 14, 21, 30, 45, 60, 90};
    private static final int[] COLLATERAL_PERCENTS = {50, 100, 150, 200};

    private @Nullable String currency;
    private long amount;
    private int interestBps;
    private int days;
    private @Nullable UUID borrower;
    private @Nullable String collateralCurrency;
    private int collateralPercent = 100;

    public LoanOfferMenu(GeoEconomyPlugin plugin, Player viewer) {
        super(plugin, viewer, 5, plugin.messages().get("menu.lo-title"));
        var rules = plugin.settings().loans();
        this.interestBps = nearest(INTEREST_STEPS, Math.min(500, rules.maxInterestBps()), rules.maxInterestBps());
        this.days = nearest(DAY_STEPS, Math.min(7, rules.maxDays()), rules.maxDays());
    }

    /** The step closest to {@code want} that does not go above {@code cap}. */
    private static int nearest(int[] steps, int want, int cap) {
        int best = steps[0];
        for (int s : steps) {
            if (s <= cap && s <= want) {
                best = s;
            }
        }
        return best;
    }

    private int step(int[] steps, int current, boolean forward, int cap) {
        List<Integer> allowed = new ArrayList<>();
        for (int s : steps) {
            if (s <= cap) {
                allowed.add(s);
            }
        }
        if (allowed.isEmpty()) {
            return current;
        }
        int at = allowed.indexOf(current);
        if (at < 0) {
            at = 0;
        }
        return allowed.get(Math.floorMod(at + (forward ? 1 : -1), allowed.size()));
    }

    private long collateralAmount() {
        return amount * collateralPercent / 100;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        var rules = plugin.settings().loans();
        if (!rules.enabled()) {
            messages.send(viewer, "loan.err-disabled");
            dismiss();
            return;
        }
        Runnable self = this::open;

        // what you lend
        if (currency == null) {
            set(10, Icons.item(Material.GOLD_NUGGET, messages.get("menu.lo-currency-name"), messages.getList("menu.lo-currency-none-lore")), click -> pickCurrency());
        } else {
            long held = plugin.ledger().balance(viewer.getUniqueId(), currency);
            set(10, Icons.item(Icons.forCurrency(plugin, currency), messages.get("menu.lo-currency-set", Messages.p("name", plugin.nameOf(currency))),
                    messages.getList("menu.lo-currency-lore", Messages.p("held", plugin.format(currency, held)))), click -> pickCurrency());
        }
        if (currency == null) {
            set(12, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.lo-amount-name"), messages.getList("menu.lo-amount-need-currency")));
        } else {
            long held = plugin.ledger().balance(viewer.getUniqueId(), currency);
            set(12, Icons.item(Material.EMERALD, messages.get("menu.lo-amount-set", Messages.p("amount", plugin.format(currency, amount))),
                    messages.getList("menu.lo-amount-lore")), click -> new StepperMenu(plugin, viewer, messages.get("menu.lo-amount-title"), currency,
                    amount, rules.minAmount(), held, v -> List.of(messages.get("menu.lo-amount-detail", Messages.p("held", plugin.format(currency, held)))),
                    value -> {
                        amount = value;
                        self.run();
                    }, self).open());
        }
        set(14, Icons.item(Material.COMPARATOR, messages.get("menu.lo-interest-name", Messages.p("percent", CurrencyCommandAccess.percent(interestBps))),
                messages.getList("menu.lo-cycle-lore", Messages.p("max", CurrencyCommandAccess.percent(rules.maxInterestBps())))), click -> {
            interestBps = step(INTEREST_STEPS, interestBps, click != ClickType.RIGHT && click != ClickType.SHIFT_RIGHT, rules.maxInterestBps());
            refresh();
        });
        set(16, Icons.item(Material.CLOCK, messages.get("menu.lo-days-name", Messages.p("days", days)),
                messages.getList("menu.lo-cycle-lore", Messages.p("max", rules.maxDays() + " days"))), click -> {
            days = step(DAY_STEPS, days, click != ClickType.RIGHT && click != ClickType.SHIFT_RIGHT, rules.maxDays());
            refresh();
        });

        // who may take it
        List<Component> whoLore = new ArrayList<>(messages.getList("menu.lo-who-lore"));
        set(28, borrower == null
                        ? Icons.item(Material.PLAYER_HEAD, messages.get("menu.lo-who-anyone"), whoLore)
                        : Icons.head(borrower, messages.get("menu.lo-who-one", Messages.p("player", GeoEconomyPlugin.playerName(borrower))), whoLore),
                click -> {
                    if (click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT) {
                        borrower = null;
                        refresh();
                    } else {
                        new PlayerPickerMenu(plugin, viewer, messages.get("menu.lo-who-title"), chosen -> {
                            borrower = chosen;
                            self.run();
                        }, self).open();
                    }
                });

        // collateral
        if (collateralCurrency == null) {
            set(30, Icons.item(Material.IRON_INGOT, messages.get("menu.lo-collateral-none"), messages.getList("menu.lo-collateral-none-lore")), click -> pickCollateral());
        } else {
            set(30, Icons.item(Icons.forCurrency(plugin, collateralCurrency), messages.get("menu.lo-collateral-set", Messages.p("name", plugin.nameOf(collateralCurrency))),
                    messages.getList("menu.lo-collateral-lore")), click -> {
                if (click == ClickType.RIGHT || click == ClickType.SHIFT_RIGHT) {
                    collateralCurrency = null;
                    refresh();
                } else {
                    pickCollateral();
                }
            });
            set(32, Icons.item(Material.CHEST, messages.get("menu.lo-collateral-amount", Messages.p("amount", plugin.format(collateralCurrency, collateralAmount())),
                            Messages.p("percent", collateralPercent)), messages.getList("menu.lo-cycle-lore", Messages.p("max", "200%"))), click -> {
                int at = 0;
                for (int i = 0; i < COLLATERAL_PERCENTS.length; i++) {
                    if (COLLATERAL_PERCENTS[i] == collateralPercent) {
                        at = i;
                    }
                }
                boolean forward = click != ClickType.RIGHT && click != ClickType.SHIFT_RIGHT;
                collateralPercent = COLLATERAL_PERCENTS[Math.floorMod(at + (forward ? 1 : -1), COLLATERAL_PERCENTS.length)];
                refresh();
            });
        }

        // the offer
        List<Component> summary = new ArrayList<>();
        boolean ready = currency != null && amount >= rules.minAmount();
        if (ready) {
            long interest = amount * interestBps / 10_000;
            summary.addAll(messages.getList("menu.lo-summary-lore", Messages.p("amount", plugin.format(currency, amount)),
                    Messages.p("interest", plugin.format(currency, interest)), Messages.p("total", plugin.format(currency, amount + interest)),
                    Messages.p("days", days), Messages.p("who", borrower == null ? "anyone" : GeoEconomyPlugin.playerName(borrower))));
            if (collateralCurrency != null) {
                summary.add(messages.get("menu.lo-summary-collateral", Messages.p("amount", plugin.format(collateralCurrency, collateralAmount()))));
            }
            set(34, Icons.item(Material.WRITABLE_BOOK, messages.get("menu.lo-offer-name"), summary), click -> submit());
        } else {
            set(34, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.lo-offer-bad"),
                    messages.getList("menu.lo-offer-bad-lore", Messages.p("min", Messages.minorText(rules.minAmount())))));
        }
        set(40, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new LoansMenu(plugin, viewer, 0).open());
    }

    private void pickCurrency() {
        Runnable self = this::open;
        new CurrencyPickerMenu(plugin, viewer, plugin.messages().get("menu.lo-currency-title"),
                c -> plugin.ledger().balance(viewer.getUniqueId(), c.id()) > 0, chosen -> {
            if (!chosen.equals(currency)) {
                currency = chosen;
                long held = plugin.ledger().balance(viewer.getUniqueId(), chosen);
                amount = Math.max(plugin.settings().loans().minAmount(), Math.min(held, held / 10));
            }
            self.run();
        }, self).open();
    }

    private void pickCollateral() {
        Runnable self = this::open;
        new CurrencyPickerMenu(plugin, viewer, plugin.messages().get("menu.lo-collateral-title"), c -> true, chosen -> {
            collateralCurrency = chosen;
            self.run();
        }, self).open();
    }

    private void submit() {
        Messages messages = plugin.messages();
        if (currency == null) {
            return;
        }
        long collateral = 0;
        String collateralId = "";
        if (collateralCurrency != null) {
            collateral = collateralAmount();
            collateralId = collateralCurrency;
            if (collateral <= 0) {
                messages.send(viewer, "generic.bad-amount");
                return;
            }
        }
        var outcome = plugin.loans().offer(viewer.getUniqueId(), currency, amount, interestBps, days, collateralId, collateral, borrower);
        if (outcome.ok() && borrower != null) {
            LoanReport.tell(plugin, borrower, "loan.offered-to-you", LoanView.placeholders(plugin, outcome.loan()));
        }
        if (LoanReport.send(plugin, viewer, LoanReport.Kind.OFFER, outcome)) {
            new MyLoansMenu(plugin, viewer, 0).open();
        } else {
            refresh();
        }
    }
}
