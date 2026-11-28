package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.loan.Loan;
import io.github.itskorvael.geoeconomy.loan.LoanView;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;

/** Loans you are part of, as lender or borrower, and your own open offers. Click one to repay, forgive or cancel. */
public final class MyLoansMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;

    public MyLoansMenu(GeoEconomyPlugin plugin, Player viewer, int page) {
        super(plugin, viewer, 6, plugin.messages().get("menu.mine-title"));
        this.page = page;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Loan> mine = plugin.loans().loansOf(viewer.getUniqueId());
        int start = page * PER_PAGE;

        if (mine.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.mine-empty-name"), messages.getList("menu.mine-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < mine.size(); i++) {
            Loan loan = mine.get(start + i);
            boolean lender = loan.lender().equals(viewer.getUniqueId());
            TagResolver[] terms = LoanView.placeholders(plugin, loan);
            Material icon = loan.status() == Loan.Status.OFFER ? Material.WRITABLE_BOOK
                    : loan.status() == Loan.Status.DEFAULTED ? Material.REDSTONE : lender ? Material.EMERALD : Material.PAPER;
            set(i, Icons.item(icon, messages.get(lender ? "menu.mine-name-lender" : "menu.mine-name-borrower", terms),
                    messages.getList("menu.mine-lore", terms)), click -> new LoanDetailMenu(plugin, viewer, loan.id()).open());
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new MyLoansMenu(plugin, viewer, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new LoansMenu(plugin, viewer, 0).open());
        if (start + PER_PAGE < mine.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new MyLoansMenu(plugin, viewer, page + 1).open());
        }
    }
}
