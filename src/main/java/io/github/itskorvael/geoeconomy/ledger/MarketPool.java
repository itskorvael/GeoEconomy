package io.github.itskorvael.geoeconomy.ledger;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A pool holding two currencies. Price follows the ratio of the reserves, so
 * buying one currency with the other pushes its price up. A pair of
 * currencies has at most one pool; {@code a} sorts before {@code b}.
 * Anyone can add liquidity and gets shares in proportion; withdrawing burns
 * shares for the same proportion of whatever the pool now holds, which includes
 * the part of every trade fee that stays in the pool.
 */
public final class MarketPool {

    private final String a;
    private final String b;
    private final UUID opener;
    private final long openedAt;
    private volatile long reserveA;
    private volatile long reserveB;
    private volatile long totalShares;
    private final Map<UUID, Long> shares = new HashMap<>();
    private final Map<UUID, Long> lockedUntil = new HashMap<>();

    MarketPool(String a, String b, UUID opener, long openedAt, long reserveA, long reserveB) {
        this.a = a;
        this.b = b;
        this.opener = opener;
        this.openedAt = openedAt;
        this.reserveA = reserveA;
        this.reserveB = reserveB;
    }

    /** The key for a pair, whichever order it is given in. */
    public static String key(String x, String y) {
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    public String key() {
        return key(a, b);
    }

    public String a() {
        return a;
    }

    public String b() {
        return b;
    }

    public UUID opener() {
        return opener;
    }

    public long openedAt() {
        return openedAt;
    }

    public boolean has(String currency) {
        return a.equals(currency) || b.equals(currency);
    }

    public String other(String currency) {
        return a.equals(currency) ? b : a;
    }

    public long reserve(String currency) {
        return a.equals(currency) ? reserveA : reserveB;
    }

    /** Liquidity shares outstanding. Each provider owns a proportion of the pool equal to their shares / this. */
    public long totalShares() {
        return totalShares;
    }

    void totalShares(long totalShares) {
        this.totalShares = totalShares;
    }

    long sharesOf(UUID provider) {
        return shares.getOrDefault(provider, 0L);
    }

    void setShares(UUID provider, long amount) {
        if (amount <= 0) {
            shares.remove(provider);
        } else {
            shares.put(provider, amount);
        }
    }

    /** When this provider may take money out again (millis); 0 or past means they may. */
    long lockedUntil(UUID provider) {
        return lockedUntil.getOrDefault(provider, 0L);
    }

    void lockUntil(UUID provider, long until) {
        if (until <= 0) {
            lockedUntil.remove(provider);
        } else {
            lockedUntil.put(provider, until);
        }
    }

    Map<UUID, Long> providers() {
        return Map.copyOf(shares);
    }

    void set(long newReserveA, long newReserveB) {
        this.reserveA = newReserveA;
        this.reserveB = newReserveB;
    }

    /** Units of {@code of} priced in {@code in}: how much {@code in} one {@code of} is worth here. */
    public double price(String of, String in) {
        return Amm.spot(reserve(of), reserve(in));
    }
}
