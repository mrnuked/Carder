package ru.nukedo.cards;

import android.content.Intent;
import android.os.Bundle;
import android.util.AtomicFile;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TransferActivity extends WalletScreen {
    private static final int SCAN = 11;
    private WalletStore store;
    private TransferCodec.Collector collector = new TransferCodec.Collector();
    private final ArrayList<String> pages = new ArrayList<>();
    private boolean sending;
    private int position;
    private AtomicFile snapshot;
    private String sessionId;
    private BackupFlow backup;
    private boolean qrConfirmed;
    private boolean hasPictures, hasDetails;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String mode = getIntent().getStringExtra("mode");
        if ("backup".equals(mode) || "restore".equals(mode)) {
            backup = (BackupFlow)getLastNonConfigurationInstance();
            if (backup == null) backup = new BackupFlow(this, "backup".equals(mode), state);
            backup.attach(this);
            return;
        }
        store = new WalletStore(this);
        sending = "export".equals(mode);
        qrConfirmed = state != null && state.getBoolean("qrConfirmed");
        hasPictures = state != null && state.getBoolean("hasPictures");
        hasDetails = state != null && state.getBoolean("hasDetails");
        sessionId = state == null ? UUID.randomUUID().toString() : state.getString("session");
        if (sessionId == null) sessionId = UUID.randomUUID().toString();
        snapshot = new AtomicFile(new File(getCacheDir(), "cards-transfer-" + sessionId));
        try {
            if (state != null && state.getBoolean("snapshot")) {
                restoreSnapshot();
                position = Math.max(0, Math.min(state.getInt("position"), pages.size() - 1));
            } else if (sending) {
                List<Card> cards = store.all();
                for (Card card : cards) {
                    if (!card.frontPhoto.isEmpty() || !card.backPhoto.isEmpty()) hasPictures = true;
                    if (!card.pin.isEmpty() || !card.backText.isEmpty()) hasDetails = true;
                }
                if (!cards.isEmpty()) pages.addAll(TransferCodec.encode(cards));
            }
            show();
            if (!sending && state == null) scan();
        } catch (IllegalArgumentException | IllegalStateException | IOException ex) {
            error("Не удалось открыть перенос. Вернитесь в настройки и начните заново.");
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (backup != null) { backup.save(state); return; }
        state.putBoolean("qrConfirmed",qrConfirmed);
        state.putBoolean("hasPictures",hasPictures);
        state.putBoolean("hasDetails",hasDetails);
        state.putString("session", sessionId);
        state.putInt("position", position);
        state.putBoolean("snapshot", !pages.isEmpty());
        if (!pages.isEmpty()) {
            try { saveSnapshot(); }
            catch (IOException ex) { notice("Не удалось сохранить ход переноса."); }
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return backup; }

    @Override protected void onDestroy() {
        if (backup != null) backup.detach(isFinishing());
        if (isFinishing() && snapshot != null) snapshot.delete();
        super.onDestroy();
    }

    private void saveSnapshot() throws IOException {
        FileOutputStream stream = snapshot.startWrite();
        try {
            DataOutputStream data = new DataOutputStream(new BufferedOutputStream(stream));
            data.writeInt(pages.size());
            for (String qr : pages) data.writeUTF(qr);
            data.flush();
            snapshot.finishWrite(stream);
        } catch (IOException ex) {
            snapshot.failWrite(stream);
            throw ex;
        }
    }

    private void restoreSnapshot() throws IOException {
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(snapshot.openRead()))) {
            int count = data.readInt();
            if (count < 1 || count > 5500) throw new IOException();
            for (int i = 0; i < count; i++) {
                String qr = data.readUTF();
                if (qr.length() > 464 || !TransferCodec.isTransfer(qr)) throw new IOException();
                if (!sending) collector.accept(qr);
                pages.add(qr);
            }
        }
    }

    private void error(String message) {
        reset();
        heading("Перенос карт", this::finish, null);
        LinearLayout body = scrolling(true);
        text(body, message, 17, false);
        gap(body, 16);
        body.addView(action("Вернуться", false, this::finish), FULL, WRAP);
    }

    private void text(LinearLayout parent, String value, int sp, boolean bold) {
        TextView label = label(value, sp, bold ? TEXT : MUTED, bold);
        label.setGravity(Gravity.CENTER);
        parent.addView(label, FULL, WRAP);
    }

    private void show() {
        reset();
        heading(sending ? "Перенос карт" : "Принять карты", this::finish, null);
        if (sending) exportView();
        else importView();
    }

    private void exportView() {
        if (pages.isEmpty()) {
            error("Пока нет карт для переноса.");
            return;
        }
        if (!qrConfirmed && (hasPictures || hasDetails)) {
            LinearLayout body = scrolling(true);
            String description = hasDetails ? "В QR войдут данные карт, включая сохранённые PIN и текст с оборота."
                    : "В QR войдут названия, категории и коды карт.";
            if (hasPictures) description += " Для переноса фотографий используйте ZIP-копию.";
            text(body,description,17,false);
            gap(body,16);
            body.addView(action("Показать QR",true,() -> {qrConfirmed = true; show();}),FULL,WRAP);
            return;
        }
        cashierLight(true);
        if (pages.size() > 1) text(page, "Часть " + (position + 1) + " из " + pages.size(), 16, true);
        else text(page, "Отсканируйте QR на новом телефоне", 16, false);
        gap(page, 8);

        FrameLayout area = new FrameLayout(this);
        page.addView(area, weighted());
        BarcodePanel code = new BarcodePanel(this, "QR_CODE", pages.get(position));
        code.setBackground(rounded(0xffffffff, 12));
        code.setClipToOutline(true);
        area.addView(code, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
        area.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int side = Math.min(r - l, b - t);
            if (side > 0 && code.getLayoutParams().width != side) {
                code.setLayoutParams(new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
            }
        });
        if (pages.size() == 1) return;
        gap(page, 8);
        LinearLayout controls = new LinearLayout(this);
        addPageButton(controls, "Назад", -1);
        controls.addView(new android.view.View(this), dp(8), 1);
        addPageButton(controls, "Далее", 1);
        page.addView(controls, FULL, WRAP);
    }

    private void addPageButton(LinearLayout row, String title, int delta) {
        Button button = action(title, delta > 0, () -> {
            position += delta;
            show();
        });
        boolean active = position + delta >= 0 && position + delta < pages.size();
        button.setEnabled(active);
        button.setAlpha(active ? 1f : .45f);
        row.addView(button, new LinearLayout.LayoutParams(0, WRAP, 1));
    }

    private void importView() {
        LinearLayout body = scrolling(true);
        if (collector.complete()) {
            try {
                WalletStore.Merge plan = store.previewImport(collector.cards());
                text(body, "Новых карт: " + plan.added, 25, true);
                gap(body, 8);
                text(body, "Совпадений: " + plan.unchanged, 17, false);
                if (plan.enriched > 0) text(body, "Карт с дополнениями: " + plan.enriched, 17, false);
                gap(body, 24);
                String caption = plan.enriched > 0 ? "Сохранить карты" : plan.added > 0 ? "Добавить карты" : "Готово";
                body.addView(action(caption, true, this::confirm), FULL, WRAP);
            } catch (IllegalStateException ex) { error(ex.getMessage()); }
        } else {
            String progress = collector.received() == 0 ? "Отсканируйте QR со старого телефона"
                    : "Получено частей: " + collector.received() + " из " + collector.total();
            text(body, progress, 21, true);
            gap(body, 20);
            body.addView(action(collector.received() == 0 ? "Открыть камеру" : "Сканировать следующую часть",
                    true, this::scan), FULL, WRAP);
        }
    }

    private void scan() {
        Intent intent = new Intent(this, ScanActivity.class);
        intent.putExtra(ScanActivity.EXTRA_QR_ONLY, true);
        startActivityForResult(intent, SCAN);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (backup != null) { backup.result(request,result,data); return; }
        if (request != SCAN || result != RESULT_OK || data == null) return;
        String qr = data.getStringExtra(ScanActivity.EXTRA_VALUE);
        int previous = collector.received();
        try {
            collector.accept(qr);
            if (collector.received() > previous) pages.add(qr);
            else notice("Эта часть уже получена.");
        } catch (IllegalArgumentException ex) {
            if (collector.received() == 0) pages.clear();
            notice(ex.getMessage());
        }
        show();
    }

    private void confirm() {
        try {
            WalletStore.Merge saved = store.importAll(collector.cards());
            notice(saved.added + saved.enriched == 0 ? "Все карты уже есть на телефоне."
                    : "Добавлено карт: " + saved.added + ". Дополнено: " + saved.enriched + ".");
            setResult(RESULT_OK);
            finish();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            notice(ex.getMessage());
        }
    }
}
