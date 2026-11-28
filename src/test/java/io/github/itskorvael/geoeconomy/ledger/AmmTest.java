package io.github.itskorvael.geoeconomy.ledger;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AmmTest {

    private static final int FEE = 100; // 1%

    private static BigInteger k(long a, long b) {
        return BigInteger.valueOf(a).multiply(BigInteger.valueOf(b));
    }

    @Test
    void theFeeIsRoundedUpAndTakenOutOfWhatEntersThePool() {
        Amm.Trade trade = Amm.trade(1_000_000, 1_000_000, 10_000, FEE);
        assertEquals(100, trade.fee());
        assertEquals(9_900, trade.net());
        assertEquals(10_000, trade.fee() + trade.net());
        assertEquals(1, Amm.trade(1_000_000, 1_000_000, 1, FEE).fee(), "even a 1-unit trade pays something");
        assertEquals(0, Amm.trade(1_000_000, 1_000_000, 10_000, 0).fee());
    }

    @Test
    void buyingMovesThePriceTheRightWay() {
        long in = 100_000;
        Amm.Trade trade = Amm.trade(1_000_000, 2_000_000, in, FEE);
        double before = Amm.spot(1_000_000, 2_000_000);
        // after the trade the pool holds more of the paid-in currency, so it is worth less of the other
        double after = Amm.spot(1_000_000 + trade.net(), 2_000_000 - trade.out());
        assertTrue(after < before, "the paid-in currency got cheaper");
        assertTrue(trade.out() > 0 && trade.out() < 2_000_000);
    }

    @Test
    void theProductOfTheReservesNeverShrinks() {
        long reserveIn = 1_000_000;
        long reserveOut = 3_000_000;
        for (long in : new long[]{1, 7, 100, 12_345, 250_000, 5_000_000}) {
            Amm.Trade trade = Amm.trade(reserveIn, reserveOut, in, FEE);
            assertTrue(k(reserveIn + trade.net(), reserveOut - trade.out()).compareTo(k(reserveIn, reserveOut)) >= 0, "in " + in);
        }
    }

    @Test
    void aRoundTripNeverMakesMoney() {
        long a = 500_000;
        long b = 800_000;
        for (long spend : new long[]{10, 123, 5_000, 99_999, 400_000}) {
            Amm.Trade there = Amm.trade(a, b, spend, FEE);
            long a2 = a + there.net();
            long b2 = b - there.out();
            Amm.Trade back = Amm.trade(b2, a2, there.out(), FEE);
            assertTrue(back.out() <= spend, "spent " + spend + " got back " + back.out());
        }
    }

    @Test
    void aHugeTradeCanNeverDrainThePool() {
        Amm.Trade trade = Amm.trade(1_000, 1_000, Long.MAX_VALUE / 8, FEE);
        assertTrue(trade.out() < 1_000);
        assertTrue(trade.net() + trade.fee() == Long.MAX_VALUE / 8);
    }

    @Test
    void randomTradingKeepsTheInvariants() {
        Random random = new Random(42);
        long a = 1_000_000;
        long b = 3_000_000;
        BigInteger lastK = k(a, b);
        for (int i = 0; i < 20_000; i++) {
            if (random.nextBoolean()) {
                long in = 1 + random.nextInt(200_000);
                Amm.Trade t = Amm.trade(a, b, in, FEE);
                if (t.out() > 0) {
                    a += t.net();
                    b -= t.out();
                }
            } else {
                long in = 1 + random.nextInt(600_000);
                Amm.Trade t = Amm.trade(b, a, in, FEE);
                if (t.out() > 0) {
                    b += t.net();
                    a -= t.out();
                }
            }
            assertTrue(a > 0 && b > 0, "pool emptied at step " + i);
            assertTrue(k(a, b).compareTo(lastK) >= 0, "k shrank at step " + i);
            lastK = k(a, b);
        }
    }

    @Test
    void tradesTooSmallToMoveAnythingReturnNothing() {
        assertEquals(Amm.Trade.NONE, Amm.trade(100_000_000, 1_000, 0, FEE));
        assertEquals(0, Amm.trade(100_000_000, 1_000, 1, FEE).out());
        assertEquals(Amm.Trade.NONE, Amm.trade(0, 1_000, 50, FEE));
        assertEquals(Amm.Trade.NONE, Amm.trade(1_000, 0, 50, FEE));
        assertEquals(Amm.Trade.NONE, Amm.trade(1_000, 1_000, -5, FEE));
    }

    @Test
    void spotIsTheRatioOfTheReserves() {
        assertEquals(3.0, Amm.spot(100, 300), 1e-12);
        assertEquals(0.0, Amm.spot(0, 300), 1e-12);
    }
}
