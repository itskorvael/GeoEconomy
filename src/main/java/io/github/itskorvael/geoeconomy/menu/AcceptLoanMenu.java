package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.loan.Loan;
import io.github.itskorvael.geoeconomy.loan.LoanReport;
import io.github.itskorvael.geoeconomy.loan.LoanView;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** The terms of one offer, spelled out, with a button to take it. */
public final class AcceptLoanMenu extends Menu {

    private final long loanId;

    public AcceptLoanMenu(GeoEconomyPlugin plugin, Player viewer, long loanId) {
        super(plugin, viewer, 3, plugin.messages().get("menu.accept-title", Messages.p("id", loanId)));
        this.loanId = loanId;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Loan loan = plugin.loans().byId(loanId).filter(l -> l.status() == Loan.Status.OFFER).orElse(null);
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new LoansMenu(plugin, viewer, 0).open());
        if (loan == null) {
            set(13, Icons.item(Material.BARRIER, messages.get("menu.accept-gone-name"), messages.getList("menu.accept-gone-lore")));
            return;
        }
        var terms = LoanView.placeholders(plugin, loan);
        set(4, Icons.item(Icons.forCurrency(plugin, loan.currency()), messages.get("menu.loan-offer-name", terms), messages.getList("menu.accept-terms-lore", terms)));
        boolean collateralOk = !loan.hasCollateral() || plugin.ledger().balance(viewer.getUniqueId(), loan.collateralCurrency()) >= loan.collateralAmount();
        if (collateralOk) {
            set(13, Icons.item(Material.LIME_STAINED_GLASS_PANE, messages.get("menu.accept-yes"), messages.getList("menu.accept-yes-lore", terms)), click -> {
                var outcome = plugin.loans().accept(viewer.getUniqueId(), loanId);
                if (LoanReport.send(plugin, viewer, LoanReport.Kind.ACCEPT, outcome)) {
                    new MyLoansMenu(plugin, viewer, 0).open();
                } else {
                    refresh();
                }
            });
        } else {
            set(13, Icons.item(Material.RED_STAINED_GLASS_PANE, messages.get("menu.accept-no-collateral"), messages.getList("menu.accept-no-collateral-lore", terms)));
        }
    }
}
