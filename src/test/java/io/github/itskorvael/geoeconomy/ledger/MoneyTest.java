package io.github.itskorvael.geoeconomy.ledger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MoneyTest {

    @Test
    void convertsToWholeHundredthsWithoutDrift() {
        assertEquals(1999, Money.toMinor(19.99));
        assertEquals(30, Money.toMinor(0.1 + 0.2)); // 0.30000000000000004
        assertEquals(1, Money.toMinor(0.005)); // rounds half up for API amounts
        assertEquals(0, Money.toMinor(0.004));
    }

    @Test
    void typedAmountsRoundDownSoNobodyPaysMoreThanTheyTyped() {
        assertEquals(1234, Money.toMinorDown(12.349));
        assertEquals(0, Money.toMinorDown(0.009));
    }

    @Test
    void rejectsAmountsThatCannotBeMoney() {
        assertFalse(Money.isUsable(Double.NaN));
        assertFalse(Money.isUsable(Double.POSITIVE_INFINITY));
        assertFalse(Money.isUsable(-0.01));
        assertFalse(Money.isUsable(1e30));
        assertTrue(Money.isUsable(0));
        assertTrue(Money.isUsable(123456789.12));
    }

    @Test
    void formatsWithThousandsSeparatorsAndTwoDecimals() {
        assertEquals("0.00", Money.plain(0));
        assertEquals("0.05", Money.plain(5));
        assertEquals("1,234.50", Money.plain(123450));
        assertEquals("1,000,000.00", Money.plain(100_000_000));
        assertEquals("-3.20", Money.plain(-320));
    }

    @Test
    void pricesKeepEnoughDigitsForTinyValues() {
        assertEquals("1,234.50", Money.price(1234.5));
        assertEquals("0.2500", Money.price(0.25));
        assertEquals("0.00012345", Money.price(0.00012345));
    }

    @Test
    void roundTripsMajorAndMinor() {
        assertEquals(12.34, Money.toMajor(1234), 1e-12);
        assertEquals(0.01, Money.toMajor(1), 1e-12);
    }
}
