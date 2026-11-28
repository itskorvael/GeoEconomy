package io.github.itskorvael.geoeconomy.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShopPaymentTest {

    @Test
    void banknotesAreTheDefault() {
        assertEquals(Settings.Shops.Payment.NOTES, Settings.Shops.parse(null));
        assertEquals(Settings.Shops.Payment.NOTES, Settings.Shops.parse(""));
        assertEquals(Settings.Shops.Payment.NOTES, Settings.Shops.parse("notes"));
        assertEquals(Settings.Shops.Payment.NOTES, Settings.Shops.parse("nonsense"));
        assertEquals(Settings.Shops.Payment.NOTES, new Settings.Shops(true, 30, 1_000).payment());
    }

    @Test
    void walletAndBothAreRecognised() {
        assertEquals(Settings.Shops.Payment.WALLET, Settings.Shops.parse(" Wallet "));
        assertEquals(Settings.Shops.Payment.BOTH, Settings.Shops.parse("BOTH"));
    }
}
