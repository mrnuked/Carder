package ru.nukedo.cards;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.*;
import java.util.List;
import java.util.UUID;

/** Storage Access Framework file transfer. Large copies run off the main thread. */
final class BackupFlow {
    private static final int PICK = 28;
    private static final String READY = "ready", BUSY = "busy", IDLE = "idle", DONE = "done", ERROR = "error";
    private final Context context;
    private final WalletStore store;
    private final boolean exporting;
    private final String id;
    private final File archive;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TransferActivity view;
    private String phase = IDLE, message;
    private WalletStore.Merge preview;
    private boolean closed;

    BackupFlow(TransferActivity activity, boolean exporting, Bundle saved) {
        this.context = activity.getApplicationContext();
        this.store = new WalletStore(context);
        this.exporting = exporting;
        id = saved == null ? UUID.randomUUID().toString() : saved.getString("backupId",UUID.randomUUID().toString());
        archive = new File(context.getCacheDir(),"wallet-backup-" + id + ".zip");
        if (saved != null && READY.equals(saved.getString("backupPhase")) && !exporting && archive.isFile()) inspect(null);
        else if (saved != null && BUSY.equals(saved.getString("backupPhase"))) {
            phase = ERROR;
            message = "Копирование было прервано. Выберите файл и повторите операцию.";
        }
    }

    void attach(TransferActivity activity) {
        view = activity;
        render();
    }

    void detach(boolean finishing) {
        view = null;
        if (finishing) {
            closed = true;
            if (!BUSY.equals(phase)) archive.delete();
        }
    }
    void save(Bundle state) {
        state.putString("backupId",id);
        state.putString("backupPhase",phase);
    }

    private void chooseFile() {
        Intent pick = new Intent(exporting ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType(exporting ? "application/zip" : "*/*");
        if (exporting) pick.putExtra(Intent.EXTRA_TITLE,"Carder.zip");
        try { view.startActivityForResult(pick,PICK); }
        catch (android.content.ActivityNotFoundException ex) { view.notice("Не удалось открыть выбор файла."); }
    }
    void result(int request, int code, Intent data) {
        if (request != PICK || code != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) { view.notice("Выберите документ в системном проводнике."); return; }
        if (exporting) exportTo(uri);
        else inspect(uri);
    }

    interface Work { Runnable run() throws IOException; }

    private void work(String progress, Work action) {
        phase = BUSY;
        message = progress;
        render();
        new Thread(() -> {
            try {
                Runnable complete = action.run();
                ui.post(() -> {
                    if (closed) { archive.delete(); return; }
                    complete.run();
                    render();
                });
            } catch (IOException | RuntimeException ex) {
                ui.post(() -> {
                    archive.delete();
                    if (closed) return;
                    phase = ERROR;
                    message = ex instanceof IllegalArgumentException || ex instanceof IllegalStateException
                            ? ex.getMessage() : "Проверьте выбранный файл, свободное место и доступ к хранилищу.";
                    render();
                });
            }
        }, "CardFileTransfer").start();
    }
    private void exportTo(Uri destination) {
        work("Записываем коллекцию с фотографиями…", () -> {
            List<Card> cards = store.all();
            if (cards.isEmpty()) throw new IllegalStateException("Пока нет карт для переноса.");
            // An edit can invalidate this snapshot. Finish and verify the private copy
            // before touching the destination, without locking the wallet during ZIP I/O.
            try (OutputStream out = new FileOutputStream(archive)) {
                CardArchive.write(cards,new File(context.getFilesDir(),"photos"),out);
            }
            try (InputStream input = new FileInputStream(archive);
                 OutputStream output = context.getContentResolver().openOutputStream(destination,"wt")) {
                if (output == null) throw new IOException();
                CardArchive.copy(input,output,CardArchive.FILE_LIMIT);
            }
            archive.delete();
            return () -> { phase = DONE; message = "Копия сохранена."; };
        });
    }
    private void inspect(Uri source) {
        work("Проверяем карты и фотографии…", () -> {
            if (source != null) {
                try (InputStream input = context.getContentResolver().openInputStream(source);
                     OutputStream output = new FileOutputStream(archive)) {
                    if (input == null) throw new IOException();
                    CardArchive.copy(input,output,CardArchive.FILE_LIMIT);
                }
            }
            WalletStore.Merge result;
            try (CardArchive incoming = new CardArchive(archive)) {
                incoming.readPhotos(context.getCacheDir(), (ref, jpeg) -> CardPhotos.validateJpeg(jpeg));
                result = store.previewImport(incoming.cards);
            }
            return () -> { phase = READY; preview = result; };
        });
    }
    private void restore() {
        work("Добавляем карты…", () -> {
            WalletStore.Merge result;
            try (CardArchive incoming = new CardArchive(archive)) { result = incoming.restore(context, store); }
            archive.delete();
            return () -> { phase = DONE; message = "Добавлено карт: " + result.added + ". Дополнено: " + result.enriched + "."; };
        });
    }

    private void render() {
        if (view == null) return;
        view.reset();
        view.heading(exporting ? "Копия с фото" : "Карты из файла", view::finish, null);
        LinearLayout body = view.scrolling(true);
        String title;
        String button = null;
        Runnable click = null;
        if (BUSY.equals(phase)) {
            body.addView(new ProgressBar(view),view.dp(40),view.dp(40));
            view.gap(body,16);
            title = message;
        } else if (READY.equals(phase)) {
            title = "Новых карт: " + preview.added + "\nКарт с дополнениями: " + preview.enriched
                    + "\nСовпадений: " + preview.unchanged;
            button = preview.added + preview.enriched == 0 ? "Готово" : "Сохранить карты";
            click = preview.added + preview.enriched == 0 ? view::finish : this::restore;
        } else if (DONE.equals(phase)) {
            title = message;
            if (!exporting) view.setResult(Activity.RESULT_OK);
            button = "Готово"; click = view::finish;
        } else {
            title = ERROR.equals(phase) ? message : exporting
                    ? "Файл содержит обе стороны карт, штрихкоды, PIN и текст с оборота. Выберите место, доступное только вам и получателю."
                    : "Выберите ZIP-копию со старого телефона. Перед сохранением вы увидите, сколько карт будет добавлено и дополнено.";
            button = exporting ? "Сохранить ZIP-файл" : "Выбрать ZIP-файл"; click = this::chooseFile;
        }
        TextView text = view.label(title,18,WalletScreen.TEXT,false);
        text.setGravity(Gravity.CENTER);
        body.addView(text,WalletScreen.FULL,WalletScreen.WRAP);
        if (button != null) {
            view.gap(body,18);
            body.addView(view.action(button,true,click),WalletScreen.FULL,WalletScreen.WRAP);
        }
    }
}
