package io.github.itskorvael.geoeconomy.loan;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.UUID;

/** Tells the people involved what a loan action did. Shared by the commands and the menus so they never disagree. */
public final class LoanReport {

    public enum Kind { OFFER, CANCEL, ACCEPT, REPAY, FORGIVE }

    private LoanReport() {
    }

    /** Sends the result to {@code actor} (and a note to the other side if they're online). True if it succeeded. */
    public static boolean send(GeoEconomyPlugin plugin, Player actor, Kind kind, LoanService.Outcome outcome) {
        Messages messages = plugin.messages();
        if (!outcome.ok()) {
            var rules = plugin.settings().loans();
            messages.send(actor, "loan.err-" + outcome.result().name().toLowerCase(Locale.ROOT).replace('_', '-'),
                    Messages.p("min", io.github.itskorvael.geoeconomy.ledger.Money.plain(rules.minAmount())),
                    Messages.p("max-interest", io.github.itskorvael.geoeconomy.command.CurrencyCommandAccess.percent(rules.maxInterestBps())),
                    Messages.p("max-days", rules.maxDays()), Messages.p("max-active", rules.maxActive()));
            return false;
        }
        Loan loan = outcome.loan();
        TagResolver[] terms = LoanView.placeholders(plugin, loan);
        String paid = plugin.format(loan.currency(), outcome.amount());
        TagResolver[] withPaid = append(terms, Messages.p("paid", paid));
        switch (kind) {
            case OFFER -> messages.send(actor, "loan.offered", terms);
            case CANCEL -> messages.send(actor, "loan.cancelled", terms);
            case ACCEPT -> {
                messages.send(actor, "loan.accepted", terms);
                tell(plugin, loan.lender(), "loan.accepted-lender", terms);
            }
            case REPAY -> {
                boolean done = loan.owed() == 0;
                messages.send(actor, done ? "loan.repaid-full" : "loan.repaid-part", withPaid);
                tell(plugin, loan.lender(), done ? "loan.repaid-full-lender" : "loan.repaid-part-lender", withPaid);
            }
            case FORGIVE -> {
                messages.send(actor, "loan.forgiven", withPaid);
                if (loan.borrower() != null) {
                    tell(plugin, loan.borrower(), "loan.forgiven-borrower", withPaid);
                }
            }
        }
        return true;
    }

    /** A message to a player if they're online (offline players see the result in /loan mine). */
    public static void tell(GeoEconomyPlugin plugin, UUID who, String key, TagResolver... resolvers) {
        Player online = Bukkit.getPlayer(who);
        if (online != null) {
            plugin.messages().send(online, key, resolvers);
        }
    }

    /** Announces what happened when loans fell due. */
    public static void due(GeoEconomyPlugin plugin, LoanService.Due due) {
        Loan loan = due.loan();
        TagResolver[] terms = append(LoanView.placeholders(plugin, loan), Messages.p("collected", plugin.format(loan.currency(), due.collected())));
        String suffix = switch (due.event()) {
            case COLLECTED -> "collected";
            case DEFAULT_SEIZED -> "default-seized";
            case DEFAULT_UNPAID -> "default-unpaid";
        };
        if (loan.borrower() != null) {
            tell(plugin, loan.borrower(), "loan.due-" + suffix + "-borrower", terms);
        }
        tell(plugin, loan.lender(), "loan.due-" + suffix + "-lender", terms);
    }

    private static TagResolver[] append(TagResolver[] base, TagResolver extra) {
        TagResolver[] all = java.util.Arrays.copyOf(base, base.length + 1);
        all[base.length] = extra;
        return all;
    }
}
