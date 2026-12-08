package ru.nukedo.cards;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** UTF-8 wallet manifests and multipart QR transport. Photos travel in the file backup. */
public final class TransferCodec {
    private static final String PREFIX = "CARDS1";
    private static final String EXTENDED = "CARDS2";
    private static final int CHUNK_BYTES = 400;
    static final int MAX_BODY_BYTES = 2 * 1024 * 1024;
    static final int MAX_WALLET_BYTES = 8 * 1024 * 1024;
    private static final int MAX_CARDS = 2000;
    private static final int MAX_PARTS = MAX_BODY_BYTES / (CHUNK_BYTES - 3) + 1;
    private static final String HEX = "0123456789ABCDEF";

    private TransferCodec() {}

    public static List<String> encode(List<Card> cards) {
        boolean extended = usesExtras(cards, false);
        String json = toJson(cards, false, extended);
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("Для этой коллекции выберите перенос файлом.");
        }
        String id = digest(json);
        List<String> chunks = new ArrayList<>();
        int start = 0;
        int bytes = 0;
        for (int i = 0; i < json.length();) {
            int point = json.codePointAt(i);
            int size = point < 0x80 ? 1 : point < 0x800 ? 2 : point < 0x10000 ? 3 : 4;
            if (bytes + size > CHUNK_BYTES) {
                chunks.add(json.substring(start, i));
                start = i;
                bytes = 0;
            }
            bytes += size;
            i += Character.charCount(point);
        }
        chunks.add(json.substring(start));
        List<String> pages = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            pages.add((extended ? EXTENDED : PREFIX) + "|" + id + "|" + (i + 1) + "|" + chunks.size() + "|" + chunks.get(i));
        }
        return pages;
    }

    public static boolean isTransfer(String value) {
        return value != null && (value.startsWith(PREFIX + "|") || value.startsWith(EXTENDED + "|"));
    }

    static String toJson(List<Card> cards) {
        return toJson(cards, true, usesExtras(cards, true));
    }

    private static boolean usesExtras(List<Card> cards, boolean photos) {
        if (cards == null) throw invalid();
        for (Card c : cards) {
            if (c == null) throw invalid();
            if ("plain".equals(c.style) || "PHOTO".equals(c.format) || !c.pin.isEmpty() || !c.backText.isEmpty() || !c.printedNumber.isEmpty()
                    || photos && (!c.frontPhoto.isEmpty() || !c.backPhoto.isEmpty())) return true;
        }
        return false;
    }

    private static String toJson(List<Card> cards, boolean photos, boolean extended) {
        if (cards == null || cards.size() > MAX_CARDS) {
            throw new IllegalArgumentException("В коллекции может быть до 2000 карт.");
        }
        JSONArray entries = new JSONArray();
        for (Card card : cards) {
            if (card == null) throw invalid();
            JSONArray row = new JSONArray().put(card.name).put(card.category).put(card.style)
                    .put(card.format).put(card.value);
            if (extended) row.put(card.pin).put(card.backText)
                    .put(photos ? card.frontPhoto : "").put(photos ? card.backPhoto : "");
            entries.put(row);
        }
        try {
            JSONObject document = new JSONObject().put("v", extended ? 2 : 1).put("cards", entries);
            for (Card card : cards) {
                if (!card.printedNumber.isEmpty()) {
                    JSONArray numbers = new JSONArray();
                    for (Card item : cards) numbers.put(item.printedNumber);
                    document.put("printedNumbers", numbers);
                    break;
                }
            }
            String json = document.toString();
            if (json.getBytes(StandardCharsets.UTF_8).length > MAX_WALLET_BYTES) {
                throw new IllegalArgumentException("Коллекция слишком велика для переноса.");
            }
            return json;
        } catch (JSONException ex) {
            throw new IllegalArgumentException("Не удалось упаковать карты.", ex);
        }
    }

    static List<Card> fromJson(String body) {
        return fromJson(body, null);
    }

    private static List<Card> fromJson(String body, String qrPrefix) {
        if (body.length() > MAX_WALLET_BYTES) throw invalid();
        checkNesting(body);
        try {
            JSONTokener tokener = new JSONTokener(body);
            Object root = tokener.nextValue();
            if (!(root instanceof JSONObject) || tokener.nextClean() != 0) throw invalid();
            JSONObject document = (JSONObject) root;
            Object version = document.get("v");
            boolean extended = Integer.valueOf(2).equals(version);
            if (!extended && !Integer.valueOf(1).equals(version)) {
                throw new IllegalArgumentException("Эта версия формата переноса не поддерживается.");
            }
            if (qrPrefix != null && !qrPrefix.equals(extended ? EXTENDED : PREFIX)) throw invalid();
            JSONArray entries = document.getJSONArray("cards");
            if (entries.length() > MAX_CARDS) throw invalid();
            JSONArray numbers = document.has("printedNumbers") ? document.getJSONArray("printedNumbers") : null;
            if (numbers != null && (!extended || numbers.length() != entries.length())) throw invalid();
            List<Card> result = new ArrayList<>(entries.length());
            for (int i = 0; i < entries.length(); i++) {
                JSONArray row = entries.getJSONArray(i);
                if (row.length() != (extended ? 9 : 5)) throw invalid();
                Card c = new Card(string(row, 0), string(row, 1), string(row, 2), string(row, 3), string(row, 4),
                        extended ? string(row, 5) : "", extended ? string(row, 6) : "",
                        extended ? string(row, 7) : "", extended ? string(row, 8) : "",
                        numbers == null ? "" : string(numbers, i));
                if (!extended && ("plain".equals(c.style) || "PHOTO".equals(c.format))) throw invalid();
                if (qrPrefix != null && (!c.frontPhoto.isEmpty() || !c.backPhoto.isEmpty())) throw invalid();
                result.add(c);
            }
            return result;
        } catch (JSONException ex) {
            throw new IllegalArgumentException("Не удалось прочитать коллекцию карт.", ex);
        }
    }

    // Reject nested containers before the platform's recursive JSON parser sees external input.
    private static void checkNesting(String json) {
        int depth = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (quoted) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') quoted = false;
            } else if (c == '"') {
                quoted = true;
            } else if (c == '[' || c == '{') {
                if (++depth > 3) throw invalid();
            } else if (c == ']' || c == '}') {
                if (--depth < 0) throw invalid();
            } else if (c == '\'' || c == '/' || c == '#') {
                // Android's JSONTokener permits non-JSON quoting and comments.
                throw invalid();
            }
        }
        if (quoted || depth != 0) throw invalid();
    }

    private static String string(JSONArray row, int i) throws JSONException {
        Object value = row.get(i);
        if (!(value instanceof String)) throw invalid();
        return (String) value;
    }

    static String digest(String body) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                hex.append(HEX.charAt((hash[i] & 255) >>> 4)).append(HEX.charAt(hash[i] & 15));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Некорректные данные переноса карт.");
    }

    public static final class Collector {
        private String id;
        private String prefix;
        private int count;
        private int bodyBytes;
        private final Map<Integer, String> chunks = new HashMap<>();
        private List<Card> decoded;

        public void accept(String text) {
            if (!isTransfer(text) || text.length() > CHUNK_BYTES + 64) {
                throw new IllegalArgumentException("Нужен QR из раздела «Перенос карт».");
            }
            String[] fields = text.split("\\|", 5);
            if (fields.length != 5 || !fields[1].matches("[0-9A-F]{32}")) throw invalid();
            int page = number(fields[2]);
            int pages = number(fields[3]);
            String body = fields[4];
            int bytes = body.getBytes(StandardCharsets.UTF_8).length;
            if (page > pages || pages > MAX_PARTS || bytes == 0 || bytes > CHUNK_BYTES
                    || !Card.validUnicode(body)) throw invalid();
            if (id != null && (!id.equals(fields[1]) || !prefix.equals(fields[0]) || count != pages)) {
                throw new IllegalArgumentException("Этот QR относится к другому набору карт.");
            }
            String previous = chunks.get(page);
            if (previous != null) {
                if (!previous.equals(body)) throw invalid();
                return;
            }
            if (bodyBytes + bytes > MAX_BODY_BYTES) throw invalid();
            id = fields[1];
            prefix = fields[0];
            count = pages;
            bodyBytes += bytes;
            chunks.put(page, body);
            if (chunks.size() != count) return;

            StringBuilder all = new StringBuilder(bodyBytes);
            for (int i = 1; i <= count; i++) all.append(chunks.get(i));
            try {
                String json = all.toString();
                if (!id.equals(digest(json))) throw invalid();
                decoded = Collections.unmodifiableList(fromJson(json, prefix));
            } catch (IllegalArgumentException ex) {
                chunks.clear();
                id = null;
                count = 0;
                bodyBytes = 0;
                throw ex;
            }
        }

        private int number(String field) {
            if (!field.matches("[1-9][0-9]{0,3}")) throw invalid();
            return Integer.parseInt(field);
        }

        public int received() { return chunks.size(); }
        public int total() { return count; }
        public boolean complete() { return decoded != null; }

        public List<Card> cards() {
            if (!complete()) throw new IllegalArgumentException("Сначала отсканируйте все части.");
            return decoded;
        }
    }
}
