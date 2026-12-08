package ru.nukedo.cards;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.Result;

import java.io.IOException;
import java.util.List;

@SuppressWarnings("deprecation")
public final class ScanActivity extends WalletScreen implements TextureView.SurfaceTextureListener {
    public static final String EXTRA_FORMAT = "format";
    public static final String EXTRA_VALUE = "value";
    public static final String EXTRA_QR_ONLY = "qr_only";
    private static final int REQUEST_CAMERA = 12;

    private final HandlerThread cameraThread = new HandlerThread("WalletCamera");
    private Handler worker;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean qrOnly, resumed, askedPermission, openingFailed, cameraRequested;
    private volatile int session;
    private TextView message;
    private Button action;
    private TextureView texture;
    private FrameLayout viewport;
    // Only the camera looper may access the hardware. Some drivers block during startPreview.
    private Camera camera;
    private int previewWidth, previewHeight;
    private PreviewDecoder decoder;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        cameraThread.start();
        worker = new Handler(cameraThread.getLooper());
        qrOnly = getIntent().getBooleanExtra(EXTRA_QR_ONLY, false);
        decoder = new PreviewDecoder(qrOnly);
        askedPermission = state != null && state.getBoolean("asked");
        reset();
        heading(qrOnly ? "Перенос карт" : "Сканирование", this::finish, null);

        viewport = new FrameLayout(this);
        viewport.setBackground(rounded(Color.BLACK, 16));
        viewport.setClipToOutline(true);
        texture = new TextureView(this);
        texture.setSurfaceTextureListener(this);
        viewport.addView(texture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        viewport.addView(new Finder(), new FrameLayout.LayoutParams(-1, -1));
        viewport.setOnClickListener(v -> worker.post(this::focus));
        viewport.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitPreview());
        page.addView(viewport, weighted());
        message = label(instruction(), 16, TEXT, false);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(4), dp(10), dp(4), dp(10));
        page.addView(message, FULL, WRAP);
        action = action("Повторить", true, this::startIfReady);
        action.setVisibility(View.GONE);
        page.addView(action, FULL, WRAP);
        if (!permitted() && !askedPermission) requestCamera();
    }

    private String instruction() {
        return qrOnly ? "Наведите камеру на QR-код со старого телефона"
                : "Поместите штрихкод карты в центр кадра";
    }

    private void setMessage(String text) {
        message.setText(text);
        action.setVisibility(View.GONE);
    }

    private void offer(String info, String label, Runnable onClick) {
        message.setText(info);
        action.setText(label);
        action.setOnClickListener(v -> onClick.run());
        action.setVisibility(View.VISIBLE);
    }

    private boolean permitted() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCamera() {
        askedPermission = true;
        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == REQUEST_CAMERA) startIfReady();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("asked", askedPermission);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        openingFailed = false;
        startIfReady();
    }

    @Override protected void onPause() {
        resumed = false;
        stopSession();
        super.onPause();
    }

    @Override protected void onDestroy() {
        stopSession();
        cameraThread.quitSafely();
        super.onDestroy();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) { startIfReady(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) {}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        stopSession();
        // The camera can still own this native surface until the queued close completes.
        return !worker.post(surface::release);
    }

    private void stopSession() {
        session++;
        cameraRequested = false;
        worker.post(this::releaseCamera);
    }

    private void startIfReady() {
        if (!resumed || isFinishing() || cameraRequested || openingFailed) return;
        if (!permitted()) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                offer("Для сканирования нужен доступ к камере", "Разрешить камеру", this::requestCamera);
            } else {
                offer("Разрешите приложению использовать камеру", "Настройки разрешений", () ->
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName()))));
            }
            return;
        }
        if (!texture.isAvailable()) return;
        cameraRequested = true;
        int token = ++session;
        SurfaceTexture target = texture.getSurfaceTexture();
        int deviceAngle = 90 * getWindowManager().getDefaultDisplay().getRotation();
        setMessage("Включаем камеру…");
        worker.post(() -> openCamera(token, target, deviceAngle));
    }

    private void openCamera(int token, SurfaceTexture target, int deviceAngle) {
        if (token != session) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int count = Camera.getNumberOfCameras();
            if (count == 0) throw new IllegalStateException("No camera");
            int id = 0;
            for (int i = 0; i < count; i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { id = i; break; }
            }
            Camera.getCameraInfo(id, info);
            camera = Camera.open(id);
            int displayAngle = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                    ? (360 - (info.orientation + deviceAngle) % 360) % 360
                    : (info.orientation - deviceAngle + 360) % 360;
            camera.setDisplayOrientation(displayAngle);
            Camera.Parameters params = camera.getParameters();
            Camera.Size bufferSize = chooseSize(params.getSupportedPreviewSizes(), params.getPreviewSize());
            params.setPreviewSize(bufferSize.width, bufferSize.height);
            params.setPreviewFormat(ImageFormat.NV21);
            List<String> modes = params.getSupportedFocusModes();
            if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            else if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_AUTO))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            camera.setParameters(params);
            camera.setPreviewTexture(target);
            camera.setErrorCallback((error, source) -> { if (source == camera) cameraFailed(token); });
            camera.addCallbackBuffer(new byte[bufferSize.width * bufferSize.height * 3 / 2]);
            camera.setPreviewCallbackWithBuffer((frame, source) ->
                    receiveFrame(token, source, frame, bufferSize.width, bufferSize.height));
            camera.startPreview();
            focus();
            ui.post(() -> {
                if (session != token) return;
                previewWidth = displayAngle % 180 != 0 ? bufferSize.height : bufferSize.width;
                previewHeight = displayAngle % 180 != 0 ? bufferSize.width : bufferSize.height;
                fitPreview();
                setMessage(instruction());
            });
        } catch (RuntimeException | IOException unavailable) {
            cameraFailed(token);
        }
    }

    private static Camera.Size chooseSize(List<Camera.Size> sizes, Camera.Size fallback) {
        if (sizes == null || sizes.isEmpty()) return fallback;
        Camera.Size chosen = sizes.get(0);
        // Keep a detailed image of narrow bars without decoding a multi-megapixel buffer per frame.
        for (Camera.Size size : sizes) {
            if (Math.abs(size.width * size.height - 1280 * 720)
                    < Math.abs(chosen.width * chosen.height - 1280 * 720)) chosen = size;
        }
        return chosen;
    }

    private void fitPreview() {
        if (previewWidth == 0 || viewport.getWidth() == 0 || viewport.getHeight() == 0) return;
        float scale = Math.min((float) viewport.getWidth() / previewWidth, (float) viewport.getHeight() / previewHeight);
        int targetW = Math.round(previewWidth * scale), targetH = Math.round(previewHeight * scale);
        if (texture.getLayoutParams().width != targetW || texture.getLayoutParams().height != targetH) {
            texture.setLayoutParams(new FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER));
        }
    }

    private void focus() {
        if (camera == null) return;
        try {
            if (Camera.Parameters.FOCUS_MODE_AUTO.equals(camera.getParameters().getFocusMode()))
                camera.autoFocus((success, source) -> {});
        } catch (RuntimeException ignored) { /* Focus may be unavailable while the camera is opening. */ }
    }

    private void receiveFrame(int token, Camera source, byte[] data, int width, int height) {
        if (token != session || source != camera) return;
        Result result = decoder.decode(data, width, height);
        if (result != null && PreviewDecoder.canStore(result)) {
            ui.post(() -> {
                if (token != session || isFinishing()) return;
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_FORMAT, result.getBarcodeFormat().name())
                        .putExtra(EXTRA_VALUE, result.getText()));
                finish();
            });
            return;
        }
        if (result != null) ui.post(() -> {
            if (token == session) setMessage("Этот тип кода пока не поддерживается");
        });
        worker.postDelayed(() -> {
            if (token != session || source != camera) return;
            try { source.addCallbackBuffer(data); }
            catch (RuntimeException unavailable) { cameraFailed(token); }
        }, 80);
    }

    private void cameraFailed(int token) {
        releaseCamera();
        ui.post(() -> {
            if (token != session) return;
            cameraRequested = false;
            openingFailed = true;
            offer("Не удалось открыть камеру", "Повторить", () -> { openingFailed = false; startIfReady(); });
        });
    }

    private void releaseCamera() {
        Camera old = camera;
        camera = null;
        if (old != null) {
            try { old.setPreviewCallbackWithBuffer(null); old.stopPreview(); }
            catch (RuntimeException ignored) { /* The camera service may have disconnected. */ }
            try { old.release(); } catch (RuntimeException ignored) {}
        }
    }

    private final class Finder extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Finder() {
            super(ScanActivity.this);
            paint.setColor(0xccfff6e8);
            paint.setStrokeWidth(dp(3));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth() * .82f;
            float height = Math.min(getHeight() * .68f, qrOnly ? width : width * .52f);
            if (qrOnly) width = height;
            float left = (getWidth() - width) / 2, top = (getHeight() - height) / 2;
            float right = left + width, bottom = top + height;
            float n = Math.min(dp(21), height / 4);
            canvas.drawLines(new float[]{left,top,left+n,top,left,top,left,top+n,
                    right,top,right-n,top,right,top,right,top+n,
                    left,bottom,left+n,bottom,left,bottom,left,bottom-n,
                    right,bottom,right-n,bottom,right,bottom,right,bottom-n}, paint);
        }
    }
}
