package io.github.itskorvael.geoeconomy.loan;

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * One loan, from the moment a lender offers it until it ends. The lender's principal sits in the loans escrow account
 * while it is only an offer; the borrower's collateral sits there for as long as the loan runs.
 */
public final class Loan {

    public enum Status {
        /** Offered and waiting for a borrower. The principal is in escrow. */
        OFFER,
        /** Accepted: the borrower has the money and owes {@link #owed()}. */
        ACTIVE,
        /** Fell due and was not repaid in full. If there was collateral the lender took it and nothing more is owed. */
        DEFAULTED,
        REPAID,
        /** The lender withdrew an offer nobody had accepted. */
        CANCELLED,
        /** The lender wrote off what was still owed. */
        FORGIVEN,
        /** A currency it involved was removed by staff. */
        VOID
    }

    private final long id;
    private final UUID lender;
    private final @Nullable UUID offeredTo;
    private final String currency;
    private final long principal;
    private final int interestBps;
    private final int days;
    private final long createdAt;
    private final String collateralCurrency;

    private @Nullable UUID borrower;
    private Status status;
    private long total;
    private long owed;
    private long acceptedAt;
    private long dueAt;
    private long collateralAmount;
    private boolean collateralHeld;

    Loan(long id, UUID lender, @Nullable UUID offeredTo, String currency, long principal, int interestBps, int days, long createdAt,
         String collateralCurrency, long collateralAmount) {
        this.id = id;
        this.lender = lender;
        this.offeredTo = offeredTo;
        this.currency = currency;
        this.principal = principal;
        this.interestBps = interestBps;
        this.days = days;
        this.createdAt = createdAt;
        this.collateralCurrency = collateralCurrency;
        this.collateralAmount = collateralAmount;
        this.status = Status.OFFER;
        this.total = principal + interest(principal, interestBps);
        this.owed = this.total;
    }

    /** The flat interest for the whole term, rounded to the nearest unit (half up). */
    public static long interest(long principal, int interestBps) {
        return java.math.BigInteger.valueOf(principal).multiply(java.math.BigInteger.valueOf(interestBps))
                .add(java.math.BigInteger.valueOf(5_000)).divide(java.math.BigInteger.valueOf(10_000)).longValueExact();
    }

    public long id() {
        return id;
    }

    public UUID lender() {
        return lender;
    }

    /** The one player this offer is for, or null if anyone may take it. */
    public @Nullable UUID offeredTo() {
        return offeredTo;
    }

    public @Nullable UUID borrower() {
        return borrower;
    }

    public String currency() {
        return currency;
    }

    public long principal() {
        return principal;
    }

    public int interestBps() {
        return interestBps;
    }

    public int days() {
        return days;
    }

    public long createdAt() {
        return createdAt;
    }

    public Status status() {
        return status;
    }

    /** Principal plus interest. */
    public long total() {
        return total;
    }

    /** What is still to be repaid. */
    public long owed() {
        return owed;
    }

    public long acceptedAt() {
        return acceptedAt;
    }

    public long dueAt() {
        return dueAt;
    }

    public String collateralCurrency() {
        return collateralCurrency;
    }

    public long collateralAmount() {
        return collateralAmount;
    }

    /** True while the collateral is still locked in escrow (not yet returned or taken). */
    public boolean collateralHeld() {
        return collateralHeld;
    }

    public boolean hasCollateral() {
        return collateralAmount > 0 && !collateralCurrency.isEmpty();
    }

    /** True while there is still something to settle: an open offer, a running loan, or a default with debt left. */
    public boolean isOpen() {
        return status == Status.OFFER || status == Status.ACTIVE || (status == Status.DEFAULTED && owed > 0);
    }

    void borrower(@Nullable UUID borrower) {
        this.borrower = borrower;
    }

    void status(Status status) {
        this.status = status;
    }

    void owed(long owed) {
        this.owed = owed;
    }

    void accepted(long acceptedAt, long dueAt) {
        this.acceptedAt = acceptedAt;
        this.dueAt = dueAt;
    }

    void collateral(long amount, boolean held) {
        this.collateralAmount = amount;
        this.collateralHeld = held;
    }

    /** Restores stored state when loading. */
    void restore(@Nullable UUID borrower, Status status, long total, long owed, long acceptedAt, long dueAt, long collateralAmount, boolean held) {
        this.borrower = borrower;
        this.status = status;
        this.total = total;
        this.owed = owed;
        this.acceptedAt = acceptedAt;
        this.dueAt = dueAt;
        this.collateralAmount = collateralAmount;
        this.collateralHeld = held;
    }
}
