package io.github.itskorvael.geoeconomy.ledger;

import java.util.UUID;

/**
 * A player-created currency. Its supply is set at creation: every
 * unit is in someone's wallet, in the currency's <em>bank</em>, or in a pool.
 * The bank is where the issuer's undistributed currency sits; it grows from the
 * trading fees paid in this currency. Changes go through {@link Ledger}.
 */
public final class Currency {

    private final String id;
    private final String name;
    private final String symbol;
    private final UUID issuer;
    private final long createdAt;
    private volatile long supply;
    private volatile long bank;
    private volatile int feeBps;
    private volatile int taxBps;
    private volatile long payoutAllowance = -1; // what the bank may still pay out, or -1 for "a full allowance"
    private volatile long payoutAt;
    private volatile long upkeepAt;
    private volatile long unusedSince;
    private volatile int bondBps;
    private volatile String icon = "";
    private volatile String description = "";

    Currency(String id, String name, String symbol, UUID issuer, long createdAt, long supply, long bank,
             int feeBps, int taxBps) {
        this.id = id;
        this.name = name;
        this.symbol = symbol;
        this.issuer = issuer;
        this.createdAt = createdAt;
        this.supply = supply;
        this.bank = bank;
        this.feeBps = feeBps;
        this.taxBps = taxBps;
    }

    /** Lower-case name; the key everywhere. */
    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String symbol() {
        return symbol;
    }

    /** The player who created it and controls its bank. */
    public UUID issuer() {
        return issuer;
    }

    public long createdAt() {
        return createdAt;
    }

    /**
     * Total units in existence. Fixed at creation; it only moves when a plugin that knows only
     * classic Vault adds money (mints) or removes it (burns), see {@link Ledger#deposit}.
     */
    public long supply() {
        return supply;
    }

    void supply(long supply) {
        this.supply = supply;
    }

    /** Units held by the bank (not in anyone's wallet and not in a pool). */
    public long bank() {
        return bank;
    }

    void bank(long bank) {
        this.bank = bank;
    }

    /**
     * The trading fee, in basis points, charged when this currency is paid <em>into</em> a pool.
     * The issuer sets it (within the server's cap); part goes to the pool's liquidity providers and the rest to the bank.
     */
    public int feeBps() {
        return feeBps;
    }

    void feeBps(int feeBps) {
        this.feeBps = feeBps;
    }

    /** The tax, in basis points, taken from shop sales priced in this currency and paid into the bank. */
    public int taxBps() {
        return taxBps;
    }

    void taxBps(int taxBps) {
        this.taxBps = taxBps;
    }

    /** What the bank could still pay out at {@link #payoutAt()}, in minor units; -1 means a full allowance. */
    long payoutAllowance() {
        return payoutAllowance;
    }

    long payoutAt() {
        return payoutAt;
    }

    void payout(long allowance, long at) {
        this.payoutAllowance = allowance;
        this.payoutAt = at;
    }

    /** The interest, in basis points, that savings bonds of this currency pay when they mature; 0 means no bonds. */
    public int bondBps() {
        return bondBps;
    }

    void bondBps(int bondBps) {
        this.bondBps = bondBps;
    }

    /** The item shown for this currency in menus, chosen by its issuer; empty means a default picked from its name. */
    public String icon() {
        return icon;
    }

    void icon(String icon) {
        this.icon = icon == null ? "" : icon;
    }

    /** A short text the issuer wrote about the currency; empty if none. */
    public String description() {
        return description;
    }

    void description(String description) {
        this.description = description == null ? "" : description;
    }

    /** When upkeep was last charged (millis), 0 before the first time. */
    long upkeepAt() {
        return upkeepAt;
    }

    void upkeepAt(long upkeepAt) {
        this.upkeepAt = upkeepAt;
    }

    /** Since when nobody but the issuer has held this currency and no market has traded it (millis), 0 if it is in use. */
    public long unusedSince() {
        return unusedSince;
    }

    void unusedSince(long unusedSince) {
        this.unusedSince = unusedSince;
    }
}
