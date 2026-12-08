package ru.nukedo.cards;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Preserve leading zeroes. A telephone, validity date or card number alone is never a PIN. */
final class PrintedPin {
    private static final String SPACE = "[\\p{Zs}\\t]*";
    private static final Pattern LABELLED = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:ПИН|PIN)" + SPACE
            + "(?:[-‐‑–—]?" + SPACE + "(?:КОД|CODE)(?![\\p{L}]))?"
            + "(?:" + SPACE + "КАРТЫ)?" + SPACE + "[:=№#.]?" + SPACE
            + "(?:\\r?\\n" + SPACE + ")?([0-9]{3,12})(?![\\p{L}\\p{N}])"
            + "(?!" + SPACE + "[/.,-]?[0-9])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static String from(String text) {
        Matcher match = LABELLED.matcher(text);
        String candidate = "";
        while (match.find()) {
            String pin = match.group(1);
            if (!candidate.isEmpty() && !candidate.equals(pin)) return "";
            candidate = pin;
        }
        return candidate;
    }

    private PrintedPin() {}
}
