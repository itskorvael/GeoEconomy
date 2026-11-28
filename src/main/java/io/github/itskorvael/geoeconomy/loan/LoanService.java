package io.github.itskorvael.geoeconomy.loan;

import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.storage.Storage;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Player-to-player loans in any currency. A lender offers money on terms they choose (a flat interest for the whole term,
 * how many days, optionally a collateral the borrower must lock, optionally for one named player). The principal is taken
 * from the lender straight away and held in an escrow account, so an offer can always be honoured. A borrower who accepts
 * receives it and owes principal plus interest until the due date. When it falls due the debt is collected from the
 * borrower's wallet; if that doesn't cover it, the loan is in default and the lender takes the collateral, if there is any.
 *
 * <p>Every unit stays inside the ledger (wallets and the escrow account) so currency totals never change. All operations
 * lock the {@link Ledger}, which is what makes the several transfers inside one of them atomic.
 */
public final class LoanService {

    public enum Result {
        OK, DISABLED, BAD_AMOUNT, BAD_INTEREST, BAD_DAYS, UNKNOWN_CURRENCY, UNKNOWN_COLLATERAL, SELF, TOO_MANY,
        INSUFFICIENT, NOT_FOUND, NOT_YOURS, NOT_OPEN, NOT_FOR_YOU, NO_COLLATERAL_FUNDS, NOT_ACTIVE
    }

    /** {@code amount} is what moved: the repayment for {@link #repay}, otherwise the principal. */
    public record Outcome(Result result, @Nullable Loan loan, long amount) {
        static Outcome failed(Result result) {
            return new Outcome(result, null, 0);
        }

        public boolean ok() {
            return result == Result.OK;
        }
    }

    public enum Event { COLLECTED, DEFAULT_SEIZED, DEFAULT_UNPAID }

    /** A loan that fell due. {@code collected} is what was taken from the borrower's wallet on the way. */
    public record Due(Loan loan, Event event, long collected) {
    }

    private static final String ESCROW_NAME = "geoeconomy-loans";
    private static final long DAY = 24L * 3_600_000L;

    private final Storage storage;
    private final Ledger ledger;
    private final Supplier<Settings> settings;
    private final Logger logger;
    private final UUID escrow = Ledger.escrowAccount(ESCROW_NAME);
    private final Map<Long, Loan> loans = new LinkedHashMap<>();

    public LoanService(Storage storage, Ledger ledger, Supplier<Settings> settings, Logger logger) {
        this.storage = storage;
        this.ledger = ledger;
        this.settings = settings;
        this.logger = logger;
    }

    /** The account that holds offered principal and locked collateral. */
    public UUID escrowAccount() {
        return escrow;
    }

    public void load() {
        synchronized (ledger) {
            loans.clear();
            ledger.registerSystemAccount(escrow, "loans");
            for (Loan loan : storage.query("SELECT * FROM loans WHERE status IN ('OFFER', 'ACTIVE', 'DEFAULTED')", rs -> {
                String to = rs.getString("offered_to");
                Loan loaded = new Loan(rs.getLong("id"), UUID.fromString(rs.getString("lender")), to == null ? null : UUID.fromString(to),
                        rs.getString("currency"), rs.getLong("principal"), rs.getInt("interest_bps"), rs.getInt("days"), rs.getLong("created_at"),
                        rs.getString("collateral_currency"), rs.getLong("collateral_amount"));
                String borrower = rs.getString("borrower");
                loaded.restore(borrower == null ? null : UUID.fromString(borrower), Loan.Status.valueOf(rs.getString("status")),
                        rs.getLong("total"), rs.getLong("owed"), rs.getLong("accepted_at"), rs.getLong("due_at"),
                        rs.getLong("collateral_amount"), rs.getInt("collateral_held") == 1);
                return loaded;
            })) {
                if (loan.isOpen()) {
                    loans.put(loan.id(), loan);
                }
            }
            logger.info(() -> "Loaded " + loans.size() + " open loan(s) and offer(s).");
        }
    }

    // ── queries ────────────────────────────────────────────────────────────

    public Optional<Loan> byId(long id) {
        synchronized (ledger) {
            return Optional.ofNullable(loans.get(id));
        }
    }

    /** Offers a player could take: not their own, and either open to anyone or made out to them. Newest first. */
    public List<Loan> offersFor(UUID viewer) {
        synchronized (ledger) {
            List<Loan> list = new ArrayList<>();
            for (Loan loan : loans.values()) {
                if (loan.status() == Loan.Status.OFFER && !loan.lender().equals(viewer)
                        && (loan.offeredTo() == null || loan.offeredTo().equals(viewer))) {
                    list.add(loan);
                }
            }
            list.sort(Comparator.comparingLong(Loan::id).reversed());
            return list;
        }
    }

    /** Everything still open that a player is part of, as lender or borrower: soonest due first, offers last. */
    public List<Loan> loansOf(UUID player) {
        synchronized (ledger) {
            List<Loan> list = new ArrayList<>();
            for (Loan loan : loans.values()) {
                if (loan.isOpen() && (loan.lender().equals(player) || player.equals(loan.borrower()))) {
                    list.add(loan);
                }
            }
            list.sort(Comparator.comparingLong((Loan l) -> l.status() == Loan.Status.OFFER ? Long.MAX_VALUE : l.dueAt()).thenComparingLong(Loan::id));
            return list;
        }
    }

    public List<Loan> allOpen() {
        synchronized (ledger) {
            return List.copyOf(loans.values());
        }
    }

    /** Sum of what the loans escrow account should hold in a currency (offered principal plus collateral locked). */
    public long escrowedIn(String currency) {
        synchronized (ledger) {
            long total = 0;
            for (Loan loan : loans.values()) {
                if (loan.status() == Loan.Status.OFFER && loan.currency().equals(currency)) {
                    total += loan.principal();
                }
                if (loan.collateralHeld() && loan.collateralCurrency().equals(currency)) {
                    total += loan.collateralAmount();
                }
            }
            return total;
        }
    }

    // ── lending ────────────────────────────────────────────────────────────

    public Outcome offer(UUID lender, String currency, long amount, int interestBps, int days,
                         String collateralCurrency, long collateralAmount, @Nullable UUID offeredTo) {
        Settings.Loans rules = settings.get().loans();
        synchronized (ledger) {
            if (!rules.enabled()) {
                return Outcome.failed(Result.DISABLED);
            }
            if (ledger.currency(currency).isEmpty()) {
                return Outcome.failed(Result.UNKNOWN_CURRENCY);
            }
            if (amount < rules.minAmount()) {
                return Outcome.failed(Result.BAD_AMOUNT);
            }
            if (interestBps < 0 || interestBps > rules.maxInterestBps()) {
                return Outcome.failed(Result.BAD_INTEREST);
            }
            if (days < 1 || days > rules.maxDays()) {
                return Outcome.failed(Result.BAD_DAYS);
            }
            if (collateralAmount > 0 && ledger.currency(collateralCurrency).isEmpty()) {
                return Outcome.failed(Result.UNKNOWN_COLLATERAL);
            }
            if (collateralAmount <= 0) {
                collateralAmount = 0;
                collateralCurrency = "";
            }
            if (offeredTo != null && offeredTo.equals(lender)) {
                return Outcome.failed(Result.SELF);
            }
            if (countOpen(lender, true) >= rules.maxActive()) {
                return Outcome.failed(Result.TOO_MANY);
            }
            Ledger.TransferResult moved = ledger.transfer(lender, escrow, currency, amount);
            if (moved != Ledger.TransferResult.OK) {
                return Outcome.failed(moved == Ledger.TransferResult.INSUFFICIENT ? Result.INSUFFICIENT : Result.BAD_AMOUNT);
            }
            long now = System.currentTimeMillis();
            long id = storage.insert("""
                    INSERT INTO loans(lender, offered_to, status, currency, principal, interest_bps, days, created_at, total, owed,
                                      collateral_currency, collateral_amount, collateral_held)
                    VALUES(?, ?, 'OFFER', ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""",
                    lender.toString(), offeredTo == null ? null : offeredTo.toString(), currency, amount, interestBps, days, now,
                    amount + Loan.interest(amount, interestBps), amount + Loan.interest(amount, interestBps), collateralCurrency, collateralAmount);
            Loan loan = new Loan(id, lender, offeredTo, currency, amount, interestBps, days, now, collateralCurrency, collateralAmount);
            loans.put(id, loan);
            storage.audit("LOAN_OFFER", lender.toString(), "loan " + id + " " + amount + " " + currency + " at " + interestBps + "bps for " + days + "d"
                    + (loan.hasCollateral() ? " collateral " + collateralAmount + " " + collateralCurrency : ""));
            return new Outcome(Result.OK, loan, amount);
        }
    }

    /** The lender takes back an offer nobody has accepted. */
    public Outcome cancelOffer(UUID lender, long id) {
        synchronized (ledger) {
            Loan loan = loans.get(id);
            if (loan == null) {
                return Outcome.failed(Result.NOT_FOUND);
            }
            if (!loan.lender().equals(lender)) {
                return Outcome.failed(Result.NOT_YOURS);
            }
            if (loan.status() != Loan.Status.OFFER) {
                return Outcome.failed(Result.NOT_OPEN);
            }
            ledger.transfer(escrow, lender, loan.currency(), loan.principal());
            close(loan, Loan.Status.CANCELLED);
            storage.audit("LOAN_CANCEL", lender.toString(), "loan " + id);
            return new Outcome(Result.OK, loan, loan.principal());
        }
    }

    // ── borrowing ──────────────────────────────────────────────────────────

    public Outcome accept(UUID borrower, long id) {
        Settings.Loans rules = settings.get().loans();
        synchronized (ledger) {
            Loan loan = loans.get(id);
            if (loan == null) {
                return Outcome.failed(Result.NOT_FOUND);
            }
            if (loan.status() != Loan.Status.OFFER) {
                return Outcome.failed(Result.NOT_OPEN);
            }
            if (loan.lender().equals(borrower)) {
                return Outcome.failed(Result.SELF);
            }
            if (loan.offeredTo() != null && !loan.offeredTo().equals(borrower)) {
                return Outcome.failed(Result.NOT_FOR_YOU);
            }
            if (countOpen(borrower, false) >= rules.maxActive()) {
                return Outcome.failed(Result.TOO_MANY);
            }
            if (loan.hasCollateral() && ledger.balance(borrower, loan.collateralCurrency()) < loan.collateralAmount()) {
                return Outcome.failed(Result.NO_COLLATERAL_FUNDS);
            }
            boolean locked = false;
            if (loan.hasCollateral()) {
                if (ledger.transfer(borrower, escrow, loan.collateralCurrency(), loan.collateralAmount()) != Ledger.TransferResult.OK) {
                    return Outcome.failed(Result.NO_COLLATERAL_FUNDS);
                }
                locked = true;
            }
            if (ledger.transfer(escrow, borrower, loan.currency(), loan.principal()) != Ledger.TransferResult.OK) {
                if (locked) {
                    ledger.transfer(escrow, borrower, loan.collateralCurrency(), loan.collateralAmount()); // undo
                }
                return Outcome.failed(Result.NOT_OPEN);
            }
            long now = System.currentTimeMillis();
            loan.borrower(borrower);
            loan.status(Loan.Status.ACTIVE);
            loan.accepted(now, now + loan.days() * DAY);
            loan.collateral(loan.collateralAmount(), locked);
            persist(loan);
            storage.audit("LOAN_ACCEPT", borrower.toString(), "loan " + id + " from " + loan.lender());
            return new Outcome(Result.OK, loan, loan.principal());
        }
    }

    /** The borrower pays toward what they owe, at most what they owe and at most what they hold. */
    public Outcome repay(UUID borrower, long id, long amount) {
        synchronized (ledger) {
            Loan loan = loans.get(id);
            if (loan == null) {
                return Outcome.failed(Result.NOT_FOUND);
            }
            if (!borrower.equals(loan.borrower())) {
                return Outcome.failed(Result.NOT_YOURS);
            }
            if (!(loan.status() == Loan.Status.ACTIVE || (loan.status() == Loan.Status.DEFAULTED && loan.owed() > 0))) {
                return Outcome.failed(Result.NOT_ACTIVE);
            }
            long pay = Math.min(Math.min(amount, loan.owed()), ledger.balance(borrower, loan.currency()));
            if (pay <= 0 || ledger.transfer(borrower, loan.lender(), loan.currency(), pay) != Ledger.TransferResult.OK) {
                return Outcome.failed(Result.INSUFFICIENT);
            }
            loan.owed(loan.owed() - pay);
            if (loan.owed() == 0) {
                returnCollateral(loan);
                close(loan, Loan.Status.REPAID);
            } else {
                persist(loan);
            }
            storage.audit("LOAN_REPAY", borrower.toString(), "loan " + id + " paid " + pay + ", " + loan.owed() + " left");
            return new Outcome(Result.OK, loan, pay);
        }
    }

    /** The lender writes off what is still owed. The borrower gets their collateral back if it is still held. */
    public Outcome forgive(UUID lender, long id) {
        synchronized (ledger) {
            Loan loan = loans.get(id);
            if (loan == null) {
                return Outcome.failed(Result.NOT_FOUND);
            }
            if (!loan.lender().equals(lender)) {
                return Outcome.failed(Result.NOT_YOURS);
            }
            if (!(loan.status() == Loan.Status.ACTIVE || loan.status() == Loan.Status.DEFAULTED)) {
                return Outcome.failed(Result.NOT_ACTIVE);
            }
            long forgiven = loan.owed();
            returnCollateral(loan);
            loan.owed(0);
            close(loan, Loan.Status.FORGIVEN);
            storage.audit("LOAN_FORGIVE", lender.toString(), "loan " + id + " forgave " + forgiven);
            return new Outcome(Result.OK, loan, forgiven);
        }
    }

    // ── due dates ──────────────────────────────────────────────────────────

    /** Settles every running loan whose due time has passed. Call regularly; returns what happened so the players can be told. */
    public List<Due> processDue(long now) {
        boolean collect = settings.get().loans().collectOnDue();
        List<Due> events = new ArrayList<>();
        synchronized (ledger) {
            for (Loan loan : List.copyOf(loans.values())) {
                if (loan.status() != Loan.Status.ACTIVE || loan.dueAt() > now) {
                    continue;
                }
                UUID borrower = loan.borrower();
                long collected = 0;
                if (collect) {
                    long take = Math.min(loan.owed(), ledger.balance(borrower, loan.currency()));
                    if (take > 0 && ledger.transfer(borrower, loan.lender(), loan.currency(), take) == Ledger.TransferResult.OK) {
                        collected = take;
                        loan.owed(loan.owed() - take);
                    }
                }
                if (loan.owed() == 0) {
                    returnCollateral(loan);
                    close(loan, Loan.Status.REPAID);
                    events.add(new Due(loan, Event.COLLECTED, collected));
                    continue;
                }
                long debt = loan.owed();
                Event event;
                if (loan.collateralHeld()) {
                    ledger.transfer(escrow, loan.lender(), loan.collateralCurrency(), loan.collateralAmount());
                    loan.collateral(loan.collateralAmount(), false);
                    loan.owed(0); // the collateral settles it
                    event = Event.DEFAULT_SEIZED;
                } else {
                    event = Event.DEFAULT_UNPAID;
                }
                loan.status(Loan.Status.DEFAULTED);
                persist(loan);
                if (!loan.isOpen()) {
                    loans.remove(loan.id());
                }
                ledger.note(loan.currency(), "LOAN_DEFAULT", borrower, loan.lender(), debt,
                        "loan #" + loan.id() + (event == Event.DEFAULT_SEIZED ? ", the lender took the collateral" : ", still owed"));
                storage.audit("LOAN_DEFAULT", borrower.toString(), "loan " + loan.id() + " owed " + debt + " " + event);
                events.add(new Due(loan, event, collected));
            }
        }
        return events;
    }

    // ── a currency was removed ─────────────────────────────────────────────

    /**
     * Staff removed a currency. Loans in it can't be settled any more and are voided (collateral held in another currency
     * goes back to the borrower). Collateral that was in the removed currency is simply gone, and the loan carries on without it.
     * Returns how many loans were affected.
     */
    public int currencyRemoved(String currency) {
        int affected = 0;
        synchronized (ledger) {
            for (Loan loan : List.copyOf(loans.values())) {
                if (loan.currency().equals(currency)) {
                    if (loan.collateralHeld() && !loan.collateralCurrency().equals(currency)) {
                        returnCollateral(loan);
                    }
                    loan.collateral(loan.collateralAmount(), false);
                    loan.owed(0);
                    close(loan, Loan.Status.VOID);
                    affected++;
                } else if (loan.hasCollateral() && loan.collateralCurrency().equals(currency)) {
                    loan.collateral(0, false);
                    persist(loan);
                    affected++;
                }
            }
        }
        return affected;
    }

    // ── internals ──────────────────────────────────────────────────────────

    /** Open offers and running loans a player is part of, as lender ({@code asLender}) or borrower. */
    private int countOpen(UUID player, boolean asLender) {
        int count = 0;
        for (Loan loan : loans.values()) {
            if (loan.isOpen() && (asLender ? loan.lender().equals(player) : player.equals(loan.borrower()))) {
                count++;
            }
        }
        return count;
    }

    private void returnCollateral(Loan loan) {
        if (loan.collateralHeld()) {
            ledger.transfer(escrow, loan.borrower(), loan.collateralCurrency(), loan.collateralAmount());
            loan.collateral(loan.collateralAmount(), false);
        }
    }

    private void close(Loan loan, Loan.Status status) {
        loan.status(status);
        persist(loan);
        loans.remove(loan.id());
    }

    private void persist(Loan loan) {
        storage.update("UPDATE loans SET status = ?, borrower = ?, total = ?, owed = ?, accepted_at = ?, due_at = ?, collateral_amount = ?, collateral_held = ? WHERE id = ?",
                loan.status().name(), loan.borrower() == null ? null : loan.borrower().toString(), loan.total(), loan.owed(), loan.acceptedAt(),
                loan.dueAt(), loan.collateralAmount(), loan.collateralHeld() ? 1 : 0, loan.id());
    }
}
