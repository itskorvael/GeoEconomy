package io.github.itskorvael.geoeconomy.atm;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AtmTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();

    private Atm atm(int feeBps) {
        return new Atm("world", 1, 2, 3, 1, 2, 2, owner, feeBps, 0);
    }

    @Test
    void feeIsAShareOfTheAmountAndRoundsDown() {
        assertEquals(200, atm(200).feeFor(customer, 10_000));
        assertEquals(1, atm(200).feeFor(customer, 50));
        assertEquals(1, atm(200).feeFor(customer, 99));
        assertEquals(2, atm(200).feeFor(customer, 100));
    }

    @Test
    void aFeeNeverRoundsDownToNothing() {
        assertEquals(1, atm(200).feeFor(customer, 10)); // the smallest note, 0.10, still pays 0.01
        assertEquals(1, atm(200).feeFor(customer, 49));
        assertEquals(1, atm(1).feeFor(customer, 10));
    }

    @Test
    void anAtmWithoutAFeeAndAnEmptyAmountStayFree() {
        assertEquals(0, atm(0).feeFor(customer, 10));
        assertEquals(0, atm(200).feeFor(customer, 0));
    }

    @Test
    void theOwnerPaysNothingAtTheirOwnAtm() {
        assertEquals(0, atm(500).feeFor(owner, 10_000));
    }

    @Test
    void noFeeMeansNoCharge() {
        assertEquals(0, atm(0).feeFor(customer, 10_000));
    }

    @Test
    void percentsReadNaturally() {
        assertEquals("2%", Atm.percent(200));
        assertEquals("1.50%", Atm.percent(150));
        assertEquals("0%", Atm.percent(0));
    }

    @Test
    void keysTellSignAndBarrelApart() {
        Atm a = atm(0);
        assertEquals("world:1,2,3", a.signKey());
        assertEquals("world:1,2,2", a.barrelKey());
    }
}
