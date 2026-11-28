package io.github.itskorvael.geoeconomy.fare;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FareServiceTest {

    private static final Map<String, String> CURRENCIES = Map.of("gld", "gold", "gold", "gold", "slv", "silver", "silver", "silver", "gold coin", "goldcoin");

    private static Optional<String> resolve(String name) {
        return Optional.ofNullable(CURRENCIES.get(name.toLowerCase()));
    }

    private static String parse(String text, List<String> out) {
        return FareService.parse(List.of(text.split(" ")), out, FareServiceTest::resolve);
    }

    @Test
    void onePrice() {
        List<String> out = new ArrayList<>();
        assertNull(parse("5 GLD", out));
        assertEquals(List.of("500 gold"), out);
    }

    @Test
    void severalPricesAreKeptInOrder() {
        List<String> out = new ArrayList<>();
        assertNull(parse("5 GLD 10 SLV", out));
        assertEquals(List.of("500 gold", "1000 silver"), out);
    }

    @Test
    void aCurrencyNameMayHaveSeveralWords() {
        List<String> out = new ArrayList<>();
        assertNull(parse("2.5 Gold Coin 10 SLV", out));
        assertEquals(List.of("250 goldcoin", "1000 silver"), out);
    }

    @Test
    void amountsRoundDownSoNobodyPaysMoreThanWritten() {
        List<String> out = new ArrayList<>();
        assertNull(parse("1.999 GLD", out));
        assertEquals(List.of("199 gold"), out);
    }

    @Test
    void badInputIsRefusedWithAReason() {
        List<String> out = new ArrayList<>();
        assertNotNull(parse("GLD", out));
        assertNotNull(parse("5", out));
        assertNotNull(parse("5 NOPE", out));
        assertNotNull(parse("0 GLD", out));
        assertTrue(parse("5 GLD 6 GLD", out).contains("only once"));
        assertTrue(out.isEmpty());
    }

    @Test
    void nothingAtAllIsRefused() {
        assertNotNull(FareService.parse(List.of(), new ArrayList<>(), FareServiceTest::resolve));
    }

    @Test
    void tooManyPricesAreRefused() {
        List<String> out = new ArrayList<>();
        Map<String, String> many = Map.of("a", "a", "b", "b", "c", "c", "d", "d", "e", "e");
        assertNotNull(FareService.parse(List.of("1", "a", "1", "b", "1", "c", "1", "d", "1", "e"), out, n -> Optional.ofNullable(many.get(n))));
    }
}
