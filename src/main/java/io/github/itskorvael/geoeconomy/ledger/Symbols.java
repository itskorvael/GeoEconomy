package io.github.itskorvael.geoeconomy.ledger;

import io.github.itskorvael.geoeconomy.config.Settings;

import java.text.Normalizer;
import java.util.Optional;

/**
 * What a currency symbol may look like. Plain letters and digits are always fine; with {@code special} on, so are
 * currency signs, maths signs and other single-character symbols ({@code $ € ¥ ₿ ★ ♥}). Anything that could hide or
 * imitate something else is refused: spaces, control and formatting characters (zero-width joiners, right-to-left
 * marks), combining marks, private-use characters, and letters from other alphabets unless the server opts in
 * (a Cyrillic "А" looks exactly like a Latin "A"). A symbol never mixes alphabets.
 */
public final class Symbols {

    private Symbols() {
    }

    /**
     * The symbol as it will be stored (normalised, ASCII letters upper-cased), or empty if it isn't allowed.
     * Normalising first means full-width {@code ＄} and {@code Ａ} become the plain {@code $} and {@code A}.
     */
    public static Optional<String> clean(String input, Settings.Symbols rules) {
        if (input == null) {
            return Optional.empty();
        }
        String text = Normalizer.normalize(input, Normalizer.Form.NFKC);
        int length = text.codePointCount(0, text.length());
        if (length < 1 || length > rules.maxLength()) {
            return Optional.empty();
        }
        StringBuilder out = new StringBuilder();
        Character.UnicodeScript script = null;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isAsciiLetter(cp) || (cp >= '0' && cp <= '9')) {
                out.appendCodePoint(Character.toUpperCase(cp));
                if (isAsciiLetter(cp)) {
                    script = merge(script, Character.UnicodeScript.LATIN);
                    if (script == null) {
                        return Optional.empty();
                    }
                }
                continue;
            }
            if (cp == '$' ? !rules.special() : cp < 128 || !allowedBeyondAscii(cp, rules)) {
                return Optional.empty();
            }
            if (Character.isLetter(cp)) {
                script = merge(script, Character.UnicodeScript.of(cp));
                if (script == null) {
                    return Optional.empty();
                }
            }
            out.appendCodePoint(cp);
        }
        return Optional.of(out.toString());
    }

    private static boolean isAsciiLetter(int cp) {
        return (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z');
    }

    /** The one script a symbol's letters may use; null when a second script shows up. */
    private static Character.UnicodeScript merge(Character.UnicodeScript seen, Character.UnicodeScript next) {
        return seen == null || seen == next ? next : null;
    }

    private static boolean allowedBeyondAscii(int cp, Settings.Symbols rules) {
        if (!Character.isDefined(cp) || Character.isISOControl(cp) || Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
            return false;
        }
        return switch (Character.getType(cp)) {
            case Character.CURRENCY_SYMBOL, Character.MATH_SYMBOL, Character.OTHER_SYMBOL -> rules.special();
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                 Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.DECIMAL_DIGIT_NUMBER ->
                    rules.otherScripts() && Character.UnicodeScript.of(cp) != Character.UnicodeScript.COMMON;
            default -> false; // marks, punctuation, formatting, private use, surrogates, separators
        };
    }
}
