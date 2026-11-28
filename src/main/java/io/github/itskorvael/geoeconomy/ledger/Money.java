package io.github.itskorvael.geoeconomy.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Money is stored as a whole number of hundredths ("minor units") so balances
 * never drift the way doubles do. This class converts at the edges.
 */
public final class Money {

    public static final int DIGITS = 2;
    private static final BigDecimal SCALE = BigDecimal.valueOf(100);

    private Money() {
    }

    /** True for finite, non-negative amounts that fit in a long once converted. */
    public static boolean isUsable(double major) {
        if (Double.isNaN(major) || Double.isInfinite(major) || major < 0) {
            return false;
        }
        return BigDecimal.valueOf(major).multiply(SCALE).compareTo(BigDecimal.valueOf(Long.MAX_VALUE / 4)) < 0;
    }

    /** Converts a typed or API amount, rounding to the nearest hundredth. Caller must check {@link #isUsable}. */
    public static long toMinor(double major) {
        return BigDecimal.valueOf(major).multiply(SCALE).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** Converts a player-typed amount, rounding DOWN so nobody is ever charged more than they typed. */
    public static long toMinorDown(double major) {
        return BigDecimal.valueOf(major).multiply(SCALE).setScale(0, RoundingMode.DOWN).longValueExact();
    }

    public static double toMajor(long minor) {
        return BigDecimal.valueOf(minor).divide(SCALE).doubleValue();
    }

    /** {@code 1,234.50}; never uses scientific notation. */
    public static String plain(long minor) {
        long abs = Math.abs(minor);
        String sign = minor < 0 ? "-" : "";
        return sign + String.format(Locale.ROOT, "%,d.%02d", abs / 100, abs % 100);
    }

    /** A price (main currency per unit) with enough digits to be meaningful for tiny values. */
    public static String price(double price) {
        if (price >= 100) {
            return String.format(Locale.ROOT, "%,.2f", price);
        }
        if (price >= 0.01) {
            return String.format(Locale.ROOT, "%.4f", price);
        }
        return String.format(Locale.ROOT, "%.8f", price);
    }
}
