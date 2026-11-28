package io.github.itskorvael.geoeconomy.ledger;

import io.github.itskorvael.geoeconomy.config.Settings;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SymbolsTest {

    private static final Settings.Symbols DEFAULT = new Settings.Symbols(true, 5, false);
    private static final Settings.Symbols PLAIN = new Settings.Symbols(false, 5, false);
    private static final Settings.Symbols ANY_ALPHABET = new Settings.Symbols(true, 5, true);

    private static Optional<String> clean(String input) {
        return Symbols.clean(input, DEFAULT);
    }

    @Test
    void lettersAndDigitsAreUpperCased() {
        assertEquals(Optional.of("GLD"), clean("gld"));
        assertEquals(Optional.of("A1"), clean("a1"));
        assertEquals(Optional.of("12345"), clean("12345"));
    }

    @Test
    void lengthIsCountedInCharactersNotBytes() {
        assertEquals(Optional.empty(), clean(""));
        assertEquals(Optional.empty(), clean("ABCDEF"));
        assertEquals(Optional.of("€€€€€"), clean("€€€€€"));
        assertEquals(Optional.of("💰"), clean("💰"), "one character outside the basic plane still counts as one");
        assertEquals(Optional.empty(), Symbols.clean("ABCD", new Settings.Symbols(true, 3, false)));
    }

    @Test
    void currencyAndOtherSignsAreAllowedWhenSpecialIsOn() {
        for (String sign : new String[]{"$", "€", "£", "¥", "₿", "★", "♥", "☘", "€A", "A$"}) {
            assertEquals(Optional.of(sign), clean(sign), sign);
        }
    }

    @Test
    void specialSignsAreRefusedWhenSpecialIsOff() {
        for (String sign : new String[]{"$", "€", "★", "A€"}) {
            assertEquals(Optional.empty(), Symbols.clean(sign, PLAIN), sign);
        }
        assertEquals(Optional.of("GLD"), Symbols.clean("GLD", PLAIN));
    }

    @Test
    void fullWidthFormsAreNormalised() {
        assertEquals(Optional.of("$"), clean("＄"));
        assertEquals(Optional.of("AB"), clean("ＡＢ"));
    }

    @Test
    void thingsThatHideOrImitateAreRefused() {
        assertEquals(Optional.empty(), clean("A B"), "space");
        assertEquals(Optional.empty(), clean("A​B"), "zero-width space");
        assertEquals(Optional.empty(), clean("A‍B"), "zero-width joiner");
        assertEquals(Optional.empty(), clean("‮AB"), "right-to-left override");
        assertEquals(Optional.empty(), clean("é"), "combining accent");
        assertEquals(Optional.empty(), clean("A\u0007"), "control character");
        assertEquals(Optional.empty(), clean(""), "private use");
        assertEquals(Optional.empty(), clean("A!"), "punctuation");
        assertEquals(Optional.empty(), clean("<b>"), "markup");
        assertEquals(Optional.empty(), clean("A/B"), "slash");
        assertEquals(Optional.empty(), clean("§"), "section sign");
    }

    @Test
    void lettersFromOtherAlphabetsAreRefusedUnlessAllowed() {
        assertEquals(Optional.empty(), clean("АВС"), "Cyrillic lookalikes of ABC");
        assertEquals(Optional.empty(), clean("é"));
        assertEquals(Optional.of("АВС"), Symbols.clean("АВС", ANY_ALPHABET));
        assertEquals(Optional.of("元"), Symbols.clean("元", ANY_ALPHABET));
    }

    @Test
    void anAlphabetIsNeverMixed() {
        assertEquals(Optional.empty(), Symbols.clean("АBC", ANY_ALPHABET), "Cyrillic А with Latin BC");
        assertEquals(Optional.of("А1"), Symbols.clean("А1", ANY_ALPHABET), "digits and signs mix with any alphabet");
        assertEquals(Optional.of("А€"), Symbols.clean("А€", ANY_ALPHABET));
    }

    @Test
    void anUnsetInputIsRefused() {
        assertEquals(Optional.empty(), Symbols.clean(null, DEFAULT));
    }
}
