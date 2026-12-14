package ru.nukedo.cards;

import android.content.Context;
import android.util.AtomicFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** One private, atomically replaced snapshot per installation. */
public final class WalletStore {
    static final Object LOCK = new Object();
    private final AtomicFile file;
    private final Context context;

    public WalletStore(Context context) {
        this.context = context.getApplicationContext();
        file = new AtomicFile(new File(context.getFilesDir(), "wallet.json"));
    }

    public List<Card> all() {
        synchronized (LOCK) {
            return read();
        }
    }

    public int countNew(List<Card> cards) {
        synchronized (LOCK) {
            return newCards(read(), cards).size();
        }
    }

    public int addAll(List<Card> cards) {
        synchronized (LOCK) {
            List<Card> existing = read();
            List<Card> additions = newCards(existing, cards);
            if (!additions.isEmpty()) {
                existing.addAll(additions);
                write(existing);
            }
            return additions.size();
        }
    }

    public void replace(Card original, Card edited) {
        synchronized (LOCK) {
            List<Card> records = read();
            int position = -1;
            for (int i = 0; i < records.size(); i++) {
                Card current = records.get(i);
                if (current.key().equals(original.key())) {
                    if (!current.sameRecord(original))
                        throw new IllegalStateException("Карта уже изменилась. Откройте её заново.");
                    position = i;
                } else if (current.key().equals(edited.key())) {
                    throw new IllegalArgumentException("Этот штрихкод уже сохранён на другой карте.");
                }
            }
            if (position < 0) throw new IllegalStateException("Карта уже удалена.");
            records.set(position, edited);
            write(records);
            if (!original.key().equals(edited.key())) {
                android.content.SharedPreferences usage = context.getSharedPreferences("card-usage",Context.MODE_PRIVATE);
                String previous = TransferCodec.digest(original.key()), next = TransferCodec.digest(edited.key());
                if (usage.contains(previous)) usage.edit()
                        .putInt(next, Math.max(usage.getInt(next,0), usage.getInt(previous,0)))
                        .remove(previous).apply();
            }
            releaseUnused(original, records);
        }
    }

    /** Commit both newly captured photos and the record, or roll back files unique to this attempt. */
    public void saveScan(Card original, String name, String category, String format, String value,
                         String pin, String text, File front, File back) {
        saveScan(original, name, category, format, value, pin, text, front, back, original == null ? "" : original.printedNumber);
    }

    public void saveScan(Card original, String name, String category, String format, String value,
                         String pin, String text, File front, File back, String printedNumber) {
        synchronized (LOCK) {
            List<File> created = new ArrayList<>();
            try {
                String frontRef = front == null ? original == null ? "" : original.frontPhoto : CardPhotos.put(context,front,created);
                String backRef = back == null ? original == null ? "" : original.backPhoto : CardPhotos.put(context,back,created);
                String key = value;
                if ("PHOTO".equals(format)) key = original != null && "PHOTO".equals(original.format)
                        ? original.value : backRef.isEmpty() ? frontRef : backRef;
                Card card = new Card(name, category, original == null ? "plain" : original.style, format,
                        key, pin, text, frontRef, backRef, printedNumber);
                if (original != null) replace(original, card);
                else if (addAll(java.util.Collections.singletonList(card)) == 0)
                    throw new IllegalArgumentException("Такая карта уже есть. Откройте её и нажмите «Редактировать».");
            } catch (RuntimeException failure) {
                for (File file : created) file.delete();
                throw failure;
            }
        }
    }

    static final class Merge {
        final List<Card> cards;
        final int added, enriched, unchanged;
        Merge(List<Card> cards, int added, int enriched, int unchanged) {
            this.cards = cards; this.added = added; this.enriched = enriched; this.unchanged = unchanged;
        }
    }

    static Merge merge(List<Card> current, List<Card> incoming) {
        Map<String, Card> all = new LinkedHashMap<>();
        for (Card c : current) all.put(c.key(), c);
        for (Card c : incoming) {
            Card old = all.get(c.key());
            all.put(c.key(), old == null ? c : old.enrich(c));
        }
        int enriched = 0;
        for (Card old : current) if (old != all.get(old.key())) enriched++;
        int added = all.size() - current.size();
        return new Merge(new ArrayList<>(all.values()), added, enriched, incoming.size()-added-enriched);
    }

    Merge previewImport(List<Card> incoming) {
        synchronized (LOCK) { return merge(read(), incoming); }
    }

    Merge importAll(List<Card> incoming) {
        synchronized (LOCK) {
            Merge result = merge(read(), incoming);
            if (result.added != 0 || result.enriched != 0) write(result.cards);
            return result;
        }
    }

    static List<Card> newCards(List<Card> existing, List<Card> candidates) {
        Set<String> seen = Card.keys(existing);
        List<Card> additions = new ArrayList<>();
        for (Card card : candidates) {
            if (seen.add(card.key())) additions.add(card);
        }
        return additions;
    }

    public boolean remove(Card card) {
        synchronized (LOCK) {
            List<Card> existing = read();
            String key = card.key();
            for (int i = 0; i < existing.size(); i++) {
                if (existing.get(i).key().equals(key)) {
                    Card removed = existing.remove(i);
                    write(existing);
                    releaseUnused(removed, existing);
                    return true;
                }
            }
            return false;
        }
    }

    private List<Card> read() {
        try (FileInputStream stream = file.openRead()) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] block = new byte[8192];
            int n;
            while ((n = stream.read(block)) != -1) {
                if (buffer.size() + n > TransferCodec.MAX_WALLET_BYTES) {
                    throw new IOException("Слишком большой файл коллекции.");
                }
                buffer.write(block, 0, n);
            }
            return TransferCodec.fromJson(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
        } catch (FileNotFoundException ex) {
            File base = file.getBaseFile();
            if (!base.exists() && !new File(base.getPath() + ".bak").exists()) return new ArrayList<>();
            throw new IllegalStateException("Не удалось открыть сохранённые карты.", ex);
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalStateException("Не удалось прочитать сохранённые карты.", ex);
        }
    }

    private void write(List<Card> cards) {
        for (Card c : cards) {
            checkPhoto(c.frontPhoto);
            checkPhoto(c.backPhoto);
        }
        byte[] data = TransferCodec.toJson(cards).getBytes(StandardCharsets.UTF_8);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(data);
            file.finishWrite(out);
        } catch (IOException ex) {
            if (out != null) file.failWrite(out);
            throw new IllegalStateException("Не удалось сохранить карты в памяти телефона.", ex);
        }
    }

    private void checkPhoto(String ref) {
        if (!ref.isEmpty() && !CardPhotos.file(context, ref).isFile()) {
            throw new IllegalStateException("Фотография карты отсутствует. Повторите сохранение снимка.");
        }
    }

    private void releaseUnused(Card previous, List<Card> remaining) {
        for (String ref : new String[]{previous.frontPhoto, previous.backPhoto}) {
            if (ref.isEmpty()) continue;
            boolean used = false;
            for (Card c : remaining) if (ref.equals(c.frontPhoto) || ref.equals(c.backPhoto)) { used = true; break; }
            if (!used) {
                File photo = CardPhotos.file(context, ref);
                photo.delete();
                CoverCache cover = CoverCache.forPhoto(context.getFilesDir(), context.getCacheDir(), photo);
                if (cover != null) cover.remove();
            }
        }
    }
}
