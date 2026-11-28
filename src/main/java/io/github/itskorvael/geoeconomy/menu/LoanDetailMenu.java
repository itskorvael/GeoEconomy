package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.loan.Loan;
import io.github.itskorvael.geoeconomy.loan.LoanReport;
import io.github.itskorvael.geoeconomy.loan.LoanView;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * One loan you are part of. A borrower gets repay buttons (a quarter, half, or everything they can); a lender can forgive what
 * is owed (shift-click, so it isn't done by accident) or take back an offer nobody accepted.
 */
public final class LoanDetailMenu extends Menu {

    private static final int[] PERCENT_SLOTS = {10, 11};
    private static final int[] PERCENTS = {25, 50};
    private static final int ALL_SLOT = 12;

    private final long loanId;

    public LoanDetailMenu(GeoEconomyPlugin plugin, Player viewer, long loanId) {
        super(plugin, viewer, 3, plugin.messages().get("menu.detail-title", Messages.p("id", loanId)));
        this.loanId = loanId;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Loan loan = plugin.loans().byId(loanId).filter(Loan::isOpen).orElse(null);
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new MyLoansMenu(plugin, viewer, 0).open());
        if (loan == null) {
            set(13, Icons.item(Material.BARRIER, messages.get("menu.accept-gone-name"), messages.getList("menu.accept-gone-lore")));
            return;
        }
        TagResolver[] terms = LoanView.placeholders(plugin, loan);
        boolean borrower = viewer.getUniqueId().equals(loan.borrower());
        boolean lender = loan.lender().equals(viewer.getUniqueId());
        set(4, Icons.item(Icons.forCurrency(plugin, loan.currency()), messages.get("menu.loan-offer-name", terms), messages.getList("menu.detail-lore", terms)));

        if (borrower && (loan.status() == Loan.Status.ACTIVE || loan.status() == Loan.Status.DEFAULTED)) {
            long held = plugin.ledger().balance(viewer.getUniqueId(), loan.currency());
            for (int i = 0; i < PERCENTS.length; i++) {
                repay(PERCENT_SLOTS[i], messages.get("menu.detail-repay-percent", Messages.p("percent", PERCENTS[i])),
                        Math.min(loan.owed() * PERCENTS[i] / 100, held), loan, terms);
            }
            repay(ALL_SLOT, messages.get("menu.detail-repay-all"), Math.min(loan.owed(), held), loan, terms);
        }
        if (lender && loan.status() == Loan.Status.OFFER) {
            set(14, Icons.item(Material.RED_STAINED_GLASS_PANE, messages.get("menu.detail-cancel"), messages.getList("menu.detail-cancel-lore", terms)), click -> {
                if (LoanReport.send(plugin, viewer, LoanReport.Kind.CANCEL, plugin.loans().cancelOffer(viewer.getUniqueId(), loanId))) {
                    new MyLoansMenu(plugin, viewer, 0).open();
                } else {
                    refresh();
                }
            });
        } else if (lender && (loan.status() == Loan.Status.ACTIVE || loan.status() == Loan.Status.DEFAULTED)) {
            set(14, Icons.item(Material.RED_STAINED_GLASS_PANE, messages.get("menu.detail-forgive"), messages.getList("menu.detail-forgive-lore", terms)), click -> {
                if (!click.isShiftClick()) {
                    messages.send(viewer, "menu.detail-forgive-shift");
                    return;
                }
                if (LoanReport.send(plugin, viewer, LoanReport.Kind.FORGIVE, plugin.loans().forgive(viewer.getUniqueId(), loanId))) {
                    new MyLoansMenu(plugin, viewer, 0).open();
                } else {
                    refresh();
                }
            });
        }
    }

    private void repay(int slot, net.kyori.adventure.text.Component name, long amount, Loan loan, TagResolver[] terms) {
        Messages messages = plugin.messages();
        if (amount <= 0) {
            set(slot, Icons.item(Material.GRAY_STAINED_GLASS_PANE, name, messages.getList("menu.detail-repay-none")));
            return;
        }
        set(slot, Icons.item(Material.LIME_STAINED_GLASS_PANE, name,
                messages.getList("menu.detail-repay-lore", Messages.p("pay", plugin.format(loan.currency(), amount)),
                        Messages.p("left", plugin.format(loan.currency(), loan.owed() - amount)))), click -> {
            LoanReport.send(plugin, viewer, LoanReport.Kind.REPAY, plugin.loans().repay(viewer.getUniqueId(), loanId, amount));
            if (plugin.loans().byId(loanId).filter(Loan::isOpen).isPresent()) {
                refresh();
            } else {
                new MyLoansMenu(plugin, viewer, 0).open();
            }
        });
    }
}
