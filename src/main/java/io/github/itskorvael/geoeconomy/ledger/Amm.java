package io.github.itskorvael.geoeconomy.ledger;

import java.math.BigInteger;

/**
 * The constant-product maths behind every pool. Pure functions over minor
 * units, so they can be tested to death without a server.
 *
 * <p>A trade pays a fee on the amount going in; the fee leaves the pool (it
 * goes to the paid-in currency's bank), and the rest is traded against the
 * reserves. Everything rounds in the pool's favour, so a round trip never
 * profits and the pool can never be drained.
 */
public final class Amm {

    public static final int BPS = 10_000;

    /** The outcome of putting {@code in} into a pool: the fee taken, the amount that entered the pool, and what comes out. */
    public record Trade(long fee, long net, long out) {
        public static final Trade NONE = new Trade(0, 0, 0);
    }

    private Amm() {
    }

    public static Trade trade(long reserveIn, long reserveOut, long in, int feeBps) {
        if (in <= 0 || reserveIn <= 0 || reserveOut <= 0) {
            return Trade.NONE;
        }
        BigInteger bps = BigInteger.valueOf(BPS);
        BigInteger fee = BigInteger.valueOf(in).multiply(BigInteger.valueOf(feeBps)).add(bps).subtract(BigInteger.ONE)
                .divide(bps); // rounded UP, so even a tiny trade pays its share
        if (fee.compareTo(BigInteger.valueOf(in)) > 0) {
            fee = BigInteger.valueOf(in);
        }
        BigInteger net = BigInteger.valueOf(in).subtract(fee);
        BigInteger out = BigInteger.valueOf(reserveOut).multiply(net)
                .divide(BigInteger.valueOf(reserveIn).add(net));
        return new Trade(fee.longValueExact(), net.longValueExact(), out.longValueExact());
    }

    /** How many units of the out-currency one unit of the in-currency is worth in this pool (no fee, no slippage). */
    public static double spot(long reserveIn, long reserveOut) {
        return reserveIn <= 0 ? 0 : (double) reserveOut / reserveIn;
    }
}
