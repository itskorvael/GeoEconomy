package io.github.itskorvael.geoeconomy.loan;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.command.CurrencyCommandAccess;
import io.github.itskorvael.geoeconomy.config.Messages;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.Locale;

/** How a loan reads in chat and in menus: the placeholders every loan message and tooltip can use. */
public final class LoanView {

    private LoanView() {
    }

    /**
     * {@code <id> <lender> <borrower> <offered> <amount> <rate> <interest> <total> <owed> <days> <collateral> <due> <status> <currency>}
     */
    public static TagResolver[] placeholders(GeoEconomyPlugin plugin, Loan loan) {
        String currency = loan.currency();
        return new TagResolver[]{
                Messages.p("id", loan.id()),
                Messages.p("lender", GeoEconomyPlugin.playerName(loan.lender())),
                Messages.p("borrower", loan.borrower() == null ? "-" : GeoEconomyPlugin.playerName(loan.borrower())),
                Messages.p("offered", loan.offeredTo() == null ? "anyone" : GeoEconomyPlugin.playerName(loan.offeredTo())),
                Messages.p("amount", plugin.format(currency, loan.principal())),
                Messages.p("rate", CurrencyCommandAccess.percent(loan.interestBps())),
                Messages.p("interest", plugin.format(currency, loan.total() - loan.principal())),
                Messages.p("total", plugin.format(currency, loan.total())),
                Messages.p("owed", plugin.format(currency, loan.owed())),
                Messages.p("days", loan.days()),
                Messages.p("collateral", loan.hasCollateral() ? plugin.format(loan.collateralCurrency(), loan.collateralAmount()) : "none"),
                Messages.p("due", loan.status() == Loan.Status.ACTIVE ? duration(loan.dueAt() - System.currentTimeMillis()) : "-"),
                Messages.p("status", loan.status().name().toLowerCase(Locale.ROOT)),
                Messages.p("currency", plugin.nameOf(currency))
        };
    }

    /** {@code 2d 5h}, {@code 3h 10m}, {@code 12m}, or {@code overdue}. */
    public static String duration(long millis) {
        if (millis <= 0) {
            return "overdue";
        }
        long minutes = millis / 60_000;
        long days = minutes / (24 * 60);
        long hours = (minutes / 60) % 24;
        long mins = minutes % 60;
        if (days > 0) {
            return days + "d " + hours + "h";
        }
        if (hours > 0) {
            return hours + "h " + mins + "m";
        }
        return Math.max(1, mins) + "m";
    }
}
