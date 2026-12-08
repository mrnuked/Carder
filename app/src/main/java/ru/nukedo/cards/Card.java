package ru.nukedo.cards;

import java.util.HashSet;
import java.util.Set;

/** A store pass. Barcode data is opaque: preserve leading zeroes, spaces and case. */
public final class Card {
    public final String name;
    public final String category;
    public final String style;
    public final String format;
    public final String value;
    public final String pin;
    public final String backText;
    public final String frontPhoto;
    public final String backPhoto;
    public final String printedNumber;

    public Card(String name, String category, String style, String format, String value) {
        this(name, category, style, format, value, "", "", "", "");
    }

    public Card(String name, String category, String style, String format, String value,
                String pin, String backText, String frontPhoto, String backPhoto) {
        this(name, category, style, format, value, pin, backText, frontPhoto, backPhoto, "");
    }

    public Card(String name, String category, String style, String format, String value,
                String pin, String backText, String frontPhoto, String backPhoto, String printedNumber) {
        this.name = label(name, 120);
        this.category = label(category, 120);
        if (this.name.isEmpty()) {
            throw new IllegalArgumentException("Введите название карты.");
        }
        if (!"leaf".equals(style) && !"coffee".equals(style) && !"book".equals(style) && !"plain".equals(style)) {
            throw new IllegalArgumentException("Неизвестная обложка карты.");
        }
        boolean photoOnly = "PHOTO".equals(format);
        if (value == null || value.isEmpty() || value.length() > 8192 || !validUnicode(value)
                || !(photoOnly ? value.matches("[0-9a-f]{64}") : BarcodeImages.isValid(format, value))) {
            throw new IllegalArgumentException("Значение не подходит для этого формата штрихкода.");
        }
        this.style = style;
        this.format = format;
        this.value = value;
        this.pin = label(pin, 120);
        if (backText == null || backText.length() > 16384 || !validUnicode(backText)
                || backText.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Для текста с оборота доступно до 16 384 символов.");
        }
        this.backText = backText;
        this.frontPhoto = photoRef(frontPhoto);
        this.backPhoto = photoRef(backPhoto);
        this.printedNumber = label(printedNumber, 120);
    }

    private static String photoRef(String ref) {
        if (ref == null || (!ref.isEmpty() && !ref.matches("[a-f0-9]{64}"))) {
            throw new IllegalArgumentException("Некорректная ссылка на фотографию карты.");
        }
        return ref;
    }

    boolean sameRecord(Card other) {
        return key().equals(other.key()) && name.equals(other.name) && category.equals(other.category)
                && style.equals(other.style) && pin.equals(other.pin) && backText.equals(other.backText)
                && frontPhoto.equals(other.frontPhoto) && backPhoto.equals(other.backPhoto)
                && printedNumber.equals(other.printedNumber);
    }

    Card enrich(Card incoming) {
        if (!(pin.isEmpty() && !incoming.pin.isEmpty() || backText.isEmpty() && !incoming.backText.isEmpty()
                || printedNumber.isEmpty() && !incoming.printedNumber.isEmpty()
                || frontPhoto.isEmpty() && !incoming.frontPhoto.isEmpty()
                || backPhoto.isEmpty() && !incoming.backPhoto.isEmpty())) return this;
        return new Card(name, category, style, format, value, pin.isEmpty() ? incoming.pin : pin,
                backText.isEmpty() ? incoming.backText : backText,
                frontPhoto.isEmpty() ? incoming.frontPhoto : frontPhoto,
                backPhoto.isEmpty() ? incoming.backPhoto : backPhoto,
                printedNumber.isEmpty() ? incoming.printedNumber : printedNumber);
    }

    private static String label(String text, int limit) {
        if (text == null || text.length() > limit || !validUnicode(text)) {
            throw new IllegalArgumentException("Название и категория должны быть не длиннее 120 символов.");
        }
        String trimmed = text.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw new IllegalArgumentException("Название и категория должны занимать одну строку.");
            }
        }
        return trimmed;
    }

    static boolean validUnicode(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == text.length() || !Character.isLowSurrogate(text.charAt(i))) return false;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    String key() {
        // Format names come from the supported barcode enumeration.
        return format + ":" + value;
    }

    static Set<String> keys(Iterable<Card> cards) {
        Set<String> keys = new HashSet<>();
        for (Card card : cards) keys.add(card.key());
        return keys;
    }
}
