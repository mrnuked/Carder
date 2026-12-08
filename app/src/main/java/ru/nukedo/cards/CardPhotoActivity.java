package ru.nukedo.cards;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public final class CardPhotoActivity extends WalletScreen implements StillCameraPreview.Events {
    public static final String EXTRA_SIDE = "side";
    public static final String EXTRA_PATH = "photo_path";
    public static final String EXTRA_CLOSE = "close_capture";
    private static final int DOCUMENT = 52, PERMISSION = 53;
    private static final String PERMISSION_PREF = "requested";

    private CardCaptureGuide guide;
    private StillCameraPreview preview;
    private CameraControls controls;
    private ImageButton shutter, flash, gallery;
    private String instruction;
    private boolean resumed, awaitingPermission, picking, taking, ready, torchOn;
    private PhotoWork work;
    private final Runnable captureTimeout = () -> {
        if (taking && resumed) {
            preview.stop();
            failed();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean front = "front".equals(getIntent().getStringExtra(EXTRA_SIDE));
        instruction = front ? "Сфотографируйте лицевую сторону карты" : "Сфотографируйте обратную сторону карты";
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6),0,dp(14),0);
        bar.addView(icon(R.drawable.ic_capture_close,"Закрыть",() -> {
            setResult(RESULT_CANCELED,new Intent().putExtra(EXTRA_CLOSE,true));
            finish();
        }),dp(48),dp(48));
        TextView title = label("Добавление карты",21,TEXT,true);
        title.setPadding(dp(6),0,0,0);
        bar.addView(title,new LinearLayout.LayoutParams(0,WRAP,1));
        page.addView(bar,FULL,dp(shortScreen() ? 48 : 56));

        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(0xff211f1d);
        page.addView(stage,weighted());
        preview = new StillCameraPreview(this,this);
        stage.addView(preview,new FrameLayout.LayoutParams(FULL,FULL));
        guide = new CardCaptureGuide(this,instruction);
        stage.addView(guide,new FrameLayout.LayoutParams(FULL,FULL));
        controls = new CameraControls(this,preview,guide,this::chooseLens);
        bar.addView(controls.toggle,WRAP,WRAP);
        page.addView(controls,FULL,WRAP);

        flash = icon(R.drawable.ic_capture_flash_off,"Включить фонарик",this::toggleTorch);
        FrameLayout.LayoutParams flashPos = new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.TOP|Gravity.END);
        flashPos.setMarginEnd(dp(6));
        flashPos.topMargin = dp(4);
        stage.addView(flash,flashPos);
        flash.setVisibility(View.GONE);

        int shutterSize = dp(shortScreen() ? 54 : 64);
        int inset = dp(shortScreen() ? 6 : 20);
        shutter = icon(R.drawable.ic_capture_shutter,"Снять фото",this::shoot);
        shutter.setPadding(dp(15),dp(15),dp(15),dp(15));
        shutter.setColorFilter(INK);
        shutter.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44796c56),rounded(CREAM,64),null));
        FrameLayout.LayoutParams shotPos = new FrameLayout.LayoutParams(shutterSize,shutterSize,
                Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM);
        shotPos.bottomMargin = inset;
        stage.addView(shutter,shotPos);

        gallery = icon(R.drawable.ic_capture_gallery,"Выбрать фото",this::document);
        gallery.setBackground(new RippleDrawable(ColorStateList.valueOf(0x557d756a),rounded(0x99302d29,26),null));
        FrameLayout.LayoutParams albumPos = new FrameLayout.LayoutParams(dp(48),dp(48),
                Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM);
        albumPos.bottomMargin = inset + (shutterSize-dp(48))/2;
        stage.addView(gallery,albumPos);
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) ->
                gallery.setTranslationX(-Math.min((r-l)*.29f,dp(104))));

        if (state != null) {
            picking = state.getBoolean("picking");
            awaitingPermission = state.getBoolean("permission");
        }
        work = (PhotoWork)getLastNonConfigurationInstance();
        if (work == null && state != null && state.getString("source") != null) {
            String name = state.getString("source");
            if (name.matches("[0-9a-f-]{36}\\.jpg")) {
                File source = new File(new File(getCacheDir(),"card-camera"),name);
                String uri = state.getString("document");
                if (source.isFile()) begin(source,uri == null ? null : Uri.parse(uri),state.getFloatArray("guide"));
            }
        }
        if (work != null) processing();
    }

    private boolean allowed() { return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED; }
    private boolean askedBefore() { return getSharedPreferences("card-photo",MODE_PRIVATE).getBoolean(PERMISSION_PREF,false); }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (work != null) work.attach(this);
        enter();
    }
    private void enter() {
        if (!resumed || isFinishing() || work != null || picking || awaitingPermission) return;
        if (allowed()) {
            guide.message(instruction);
            preview.start();
        } else if (!askedBefore()) permission();
        else guide.message("Разрешите доступ к камере или выберите фото из галереи");
    }

    private void permission() {
        if (awaitingPermission) return;
        awaitingPermission = true;
        getSharedPreferences("card-photo",MODE_PRIVATE).edit().putBoolean(PERMISSION_PREF,true).apply();
        requestPermissions(new String[]{Manifest.permission.CAMERA},PERMISSION);
    }

    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grant) {
        super.onRequestPermissionsResult(code,permissions,grant);
        if (code == PERMISSION) { awaitingPermission = false; enter(); }
    }

    @Override protected void onPause() {
        resumed = false;
        if (work != null) work.detach(false);
        taking = false;
        ready = false;
        shutter.removeCallbacks(captureTimeout);
        if (work == null) {
            shutter.setEnabled(true);
            gallery.setEnabled(true);
        }
        flash.setVisibility(View.GONE);
        preview.stop();
        controls.suspend();
        super.onPause();
    }

    @Override public void ready(CameraLens lens,List<CameraLens> lenses,float zoom,float focus) {
        ready = true;
        taking = false;
        shutter.removeCallbacks(captureTimeout);
        shutter.setEnabled(true);
        gallery.setEnabled(true);
        guide.message(instruction);
        torchOn = false;
        flash.setImageResource(R.drawable.ic_capture_flash_off);
        flash.setContentDescription("Включить фонарик");
        flash.setVisibility(lens.torch ? View.VISIBLE : View.GONE);
        controls.bind(lens,lenses,zoom,focus);
    }

    private void chooseLens(String key) {
        if (!ready || taking) return;
        ready = false;
        shutter.setEnabled(false);
        controls.hold();
        flash.setVisibility(View.GONE);
        guide.message("Переключаем камеру…");
        preview.select(key);
    }

    @Override public void focusResult(boolean success) { guide.focusResult(success); }

    private void toggleTorch() {
        if (!ready || taking) return;
        torchOn = !torchOn;
        preview.torch(torchOn);
        flash.setImageResource(torchOn ? R.drawable.ic_capture_flash : R.drawable.ic_capture_flash_off);
        flash.setContentDescription(torchOn ? "Выключить фонарик" : "Включить фонарик");
    }

    @Override public void failed() {
        ready = false;
        taking = false;
        shutter.removeCallbacks(captureTimeout);
        shutter.setEnabled(true);
        gallery.setEnabled(true);
        flash.setVisibility(View.GONE);
        controls.suspend();
        guide.message("Камера недоступна. Повторите съёмку или выберите фото");
    }

    private void shoot() {
        if (taking || work != null || awaitingPermission || picking) return;
        if (!allowed()) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) || !askedBefore()) permission();
            else startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
            return;
        }
        if (!ready) { guide.message("Включаем камеру…"); preview.start(); return; }
        if (preview.take(guide.opening())) {
            taking = true;
            controls.hold();
            shutter.setEnabled(false);
            gallery.setEnabled(false);
            shutter.postDelayed(captureTimeout,9000);
        }
    }

    @Override public void captured(File raw,float[] corners) {
        shutter.removeCallbacks(captureTimeout);
        taking = false;
        begin(raw,null,corners);
    }

    private void document() {
        if (taking || picking || work != null) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("image/*");
        try { picking = true; startActivityForResult(pick,DOCUMENT); }
        catch (ActivityNotFoundException ex) { picking = false; notice("Галерея недоступна на этом устройстве."); }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request != DOCUMENT) return;
        picking = false;
        if (result != RESULT_OK || data == null || data.getData() == null) { enter(); return; }
        try { begin(CardPhotograph.newInput(this),data.getData(),null); }
        catch (IOException ex) { notice("Не удалось открыть файл для снимка."); enter(); }
    }

    private void processing() {
        preview.stop();
        controls.suspend();
        ready = false;
        flash.setVisibility(View.GONE);
        guide.message("Выравниваем карту…");
        shutter.setEnabled(false);
        gallery.setEnabled(false);
    }

    private void begin(File input, Uri document, float[] bounds) {
        processing();
        work = new PhotoWork(getApplicationContext(),input,document,bounds);
        if (resumed) work.attach(this);
        new Thread(work, "CardPhotoProcessing").start();
    }

    private void processed(File photo) {
        work = null;
        if (photo == null) {
            shutter.setEnabled(true);
            gallery.setEnabled(true);
            notice("Не удалось обработать фото. Переснимите карту или выберите другой файл.");
            enter();
        } else {
            setResult(RESULT_OK,new Intent().putExtra(EXTRA_PATH,photo.getAbsolutePath()));
            finish();
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return work; }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("picking", picking);
        state.putBoolean("permission", awaitingPermission);
        if (work != null) {
            state.putString("source",work.input.getName());
            state.putFloatArray("guide",work.bounds);
            if (work.document != null) state.putString("document",work.document.toString());
        }
    }
    @Override protected void onDestroy() {
        if (work != null) work.detach(isFinishing());
        preview.destroy();
        super.onDestroy();
    }

    /** Keep one processing job through rotations. Save the input until Android delivers its result. */
    private static final class PhotoWork implements Runnable {
        final Context context;
        final File input;
        final Uri document;
        final float[] bounds;
        final Handler main = new Handler(Looper.getMainLooper());
        private CardPhotoActivity owner;
        private File result;
        private boolean done, canceled, delivered;

        PhotoWork(Context context, File input, Uri document, float[] bounds) {
            this.context = context; this.input = input; this.document = document; this.bounds = bounds;
        }

        void attach(CardPhotoActivity activity) { owner = activity; deliver(); }
        void detach(boolean finish) { owner = null; canceled |= finish; deliver(); }
        private void deliver() {
            if (!done || delivered) return;
            if (canceled) {
                if (result != null) result.delete();
            } else if (owner != null && !owner.isDestroyed() && !owner.isFinishing()) {
                owner.processed(result);
            } else return;
            delivered = true;
            input.delete();
        }

        @Override public void run() {
            File output = null;
            Bitmap image = null;
            try {
                if (document != null) {
                    try (InputStream stream = context.getContentResolver().openInputStream(document);
                         FileOutputStream dest = new FileOutputStream(input)) {
                        if (stream == null) throw new IOException("Пустой файл");
                        int n;
                        long count = 0;
                        byte[] buffer = new byte[32768];
                        while ((n=stream.read(buffer)) != -1) {
                            count += n;
                            if (count > 64L*1024*1024) throw new IOException("Слишком большой файл");
                            dest.write(buffer,0,n);
                        }
                    }
                }
                image = CardPhotograph.load(input);
                output = File.createTempFile("card-side-",".jpg",context.getCacheDir());
                CardPhotograph.saveFramed(image,bounds,output);
            } catch (IOException | RuntimeException error) {
                if (output != null) output.delete();
                output = null;
            } finally { if (image != null) image.recycle(); }
            File complete = output;
            main.post(() -> { result = complete; done = true; deliver(); });
        }
    }
}
