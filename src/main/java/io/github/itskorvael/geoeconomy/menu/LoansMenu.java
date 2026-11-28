package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.loan.Loan;
import io.github.itskorvael.geoeconomy.loan.LoanView;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;

/** Loan offers you can take, newest first. Click one to look at the terms and accept. */
public final class LoansMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;

    public LoansMenu(GeoEconomyPlugin plugin, Player viewer, int page) {
        super(plugin, viewer, 6, title(plugin, viewer, page));
        this.page = page;
    }

    private static Component title(GeoEconomyPlugin plugin, Player viewer, int page) {
        int pages = Math.max(1, (plugin.loans().offersFor(viewer.getUniqueId()).size() + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.loans-title", Messages.p("page", page + 1), Messages.p("pages", pages));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Loan> offers = plugin.loans().offersFor(viewer.getUniqueId());
        int start = page * PER_PAGE;

        if (offers.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.loans-empty-name"), messages.getList("menu.loans-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < offers.size(); i++) {
            Loan loan = offers.get(start + i);
            var terms = LoanView.placeholders(plugin, loan);
            set(i, Icons.item(Icons.forCurrency(plugin, loan.currency()), messages.get("menu.loan-offer-name", terms),
                    messages.getList("menu.loan-offer-lore", terms)), click -> new AcceptLoanMenu(plugin, viewer, loan.id()).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new LoansMenu(plugin, viewer, page - 1).open());
        }
        set(48, Icons.item(Material.WRITABLE_BOOK, messages.get("menu.loans-offer-name"), messages.getList("menu.loans-offer-lore")), click -> new LoanOfferMenu(plugin, viewer).open());
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new HubMenu(plugin, viewer).open());
        set(50, Icons.item(Material.BOOK, messages.get("menu.loans-mine-name"),
                messages.getList("menu.loans-mine-lore", Messages.p("count", plugin.loans().loansOf(viewer.getUniqueId()).size()))),
                click -> new MyLoansMenu(plugin, viewer, 0).open());
        if (start + PER_PAGE < offers.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new LoansMenu(plugin, viewer, page + 1).open());
        }
    }
}
