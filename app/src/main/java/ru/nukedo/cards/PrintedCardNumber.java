package ru.nukedo.cards;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PrintedCardNumber {
    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}0-9_-]{1,48}");
    private static final Pattern LABELLED = Pattern.compile(
            "(?iu)^\\s*(?:номер\\s+карты|карта\\s*№|card\\s*(?:number|no\\.?)|membership\\s*(?:id|number))"
            + "\\s*[№#:=.-]?\\s*([0-9][0-9\\p{Zs}-]{2,36}[0-9])\\s*$");
    private static final Pattern ALONE = Pattern.compile("^[0-9]{12,24}$|^[0-9]{4}(?:[\\p{Zs}-]+[0-9]{4}){2,5}$");
    private static final Pattern SERIAL = Pattern.compile("[A-Za-z]?([0-9]{10,24})");

    static boolean isSeparate(String format, String payload) {
        return "PHOTO".equals(format) || (BarcodeImages.isMatrix(format)
                && (payload == null || !IDENTIFIER.matcher(payload).matches()));
    }

    static String from(String text) {
        if (text == null) return "";
        String labelled = "", standalone = "";
        boolean ambiguous = false;
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            Matcher match = LABELLED.matcher(trimmed);
            if (match.matches()) {
                String candidate = digits(match.group(1));
                if (!labelled.isEmpty() && !labelled.equals(candidate)) return "";
                labelled = candidate;
            } else if (ALONE.matcher(trimmed).matches()) {
                String candidate = digits(trimmed);
                if (!standalone.isEmpty() && !standalone.equals(candidate)) ambiguous = true;
                standalone = candidate;
            }
        }
        return !labelled.isEmpty() ? labelled : ambiguous ? "" : standalone;
    }

    private static String digits(String number) { return number.replaceAll("[^0-9]", ""); }

    /** A decoded 2D symbol can resolve one ambiguous OCR digit in a separately printed serial. */
    static String confirmedSerial(String format, String payload, String printed) {
        if (!BarcodeImages.isMatrix(format) || payload == null || printed == null) return "";
        Matcher match = SERIAL.matcher(payload);
        if (!match.matches()) return "";
        String serial = match.group(1);
        String observed = printed.replace(" ", "").replace("-", "");
        if (observed.length() != serial.length()) return "";
        int differences = 0;
        for (int i = 0; i < observed.length(); i++) {
            char c = observed.charAt(i);
            if (c < '0' || c > '9') return "";
            if (c != serial.charAt(i) && ++differences > 1) return "";
        }
        return serial;
    }
    private PrintedCardNumber() {}
}
