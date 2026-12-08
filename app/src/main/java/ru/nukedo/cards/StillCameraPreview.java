package ru.nukedo.cards;

import android.app.Activity;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.TextureView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

/** Owns one rear camera. Opening, capture, and closing all run on the camera's looper. */
@SuppressWarnings("deprecation")
final class StillCameraPreview extends TextureView implements TextureView.SurfaceTextureListener, DisplayManager.DisplayListener {
    interface Events {
        void ready(boolean torchAvailable);
        void failed();
        void captured(File raw, float[] guide);
    }

    private final Activity host;
    private final Events events;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("CardStillCamera");
    private final Handler worker;
    // Camera is accessed on worker only. Generation invalidates callbacks from an old surface/session.
    private Camera camera;
    private volatile int generation;
    private boolean wanted, opening;
    private final DisplayManager displays;
    private int openingRotation;
    private int previewW, previewH, pictureW, pictureH;
    private boolean mirrored;

    StillCameraPreview(Activity host, Events events) {
        super(host);
        this.host = host;
        this.events = events;
        displays = host.getSystemService(DisplayManager.class);
        thread.start();
        worker = new Handler(thread.getLooper());
        setSurfaceTextureListener(this);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void start() {
        if (!wanted) displays.registerDisplayListener(this,ui);
        wanted = true;
        openIfReady();
    }
    void stop() {
        if (wanted) displays.unregisterDisplayListener(this);
        wanted = false;
        stopSession();
    }
    void destroy() { stop(); thread.quitSafely(); }

    private void stopSession() {
        generation++;
        opening = false;
        previewW = 0;
        worker.post(this::release);
    }

    private void openIfReady() {
        if (!wanted || opening || !isAvailable() || !thread.isAlive()) return;
        int token = ++generation;
        opening = true;
        SurfaceTexture target = getSurfaceTexture();
        int screenRotation = host.getWindowManager().getDefaultDisplay().getRotation() * 90;
        openingRotation = screenRotation;
        worker.post(() -> open(token, target, screenRotation));
    }

    private void open(int token, SurfaceTexture target, int screenRotation) {
        if (generation != token) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int count = Camera.getNumberOfCameras();
            if (count < 1) throw new IllegalStateException("Нет камеры");
            int selected = 0;
            for (int i = 0; i < count; i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { selected = i; break; }
            }
            Camera.getCameraInfo(selected, info);
            boolean front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            int rotation = front ? (info.orientation + screenRotation) % 360
                    : (info.orientation - screenRotation + 360) % 360;
            camera = Camera.open(selected);
            camera.setDisplayOrientation(front ? (360-rotation) % 360 : rotation);
            Camera.Parameters params = camera.getParameters();
            Camera.Size still = photoSize(params);
            Camera.Size preview = previewSize(params, still);
            params.setPictureSize(still.width, still.height);
            params.setPreviewSize(preview.width, preview.height);
            params.setJpegQuality(94);
            // Drivers return rotated pixels or set an EXIF orientation. CardPhotograph reads both.
            params.setRotation(rotation);
            List<String> focus = params.getSupportedFocusModes();
            if (focus != null && focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            else if (focus != null && focus.contains(Camera.Parameters.FOCUS_MODE_AUTO))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            List<String> flash = params.getSupportedFlashModes();
            boolean torch = flash != null && flash.contains(Camera.Parameters.FLASH_MODE_OFF)
                    && flash.contains(Camera.Parameters.FLASH_MODE_TORCH);
            if (torch) params.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
            camera.setParameters(params);
            camera.setPreviewTexture(target);
            camera.setErrorCallback((error, source) -> { if (source == camera) fail(token); });
            camera.startPreview();
            if (Camera.Parameters.FOCUS_MODE_AUTO.equals(params.getFocusMode())) {
                try { camera.autoFocus((success, source) -> {}); } catch (RuntimeException ignored) {}
            }
            boolean swap = rotation % 180 != 0;
            ui.post(() -> {
                if (generation != token) return;
                previewW = swap ? preview.height : preview.width;
                previewH = swap ? preview.width : preview.height;
                pictureW = swap ? still.height : still.width;
                pictureH = swap ? still.width : still.height;
                mirrored = front;
                fit();
                events.ready(torch);
            });
        } catch (RuntimeException | IOException ex) { fail(token); }
    }

    private static Camera.Size photoSize(Camera.Parameters p) {
        Camera.Size best = p.getPictureSize();
        List<Camera.Size> sizes = p.getSupportedPictureSizes();
        if (sizes != null) {
            // Enough detail for OCR while avoiding the largest HEIF-era sensor modes.
            double bestScore = Double.MAX_VALUE;
            for (Camera.Size s : sizes) {
                double score = Math.abs(Math.log((double)s.width*s.height / 6_000_000));
                if (score < bestScore) { best = s; bestScore = score; }
            }
        }
        return best;
    }

    private static Camera.Size previewSize(Camera.Parameters p, Camera.Size still) {
        Camera.Size best = p.getPreviewSize();
        List<Camera.Size> sizes = p.getSupportedPreviewSizes();
        double bestScore = Double.MAX_VALUE;
        if (sizes != null) for (Camera.Size s : sizes) {
            double ratio = ((double)s.width/s.height) / ((double)still.width/still.height);
            double score = 30*Math.abs(Math.log(ratio)) + Math.abs(Math.log((double)s.width*s.height/1_000_000));
            if (score < bestScore) { best = s; bestScore = score; }
        }
        return best;
    }

    private void fit() {
        if (previewW == 0 || getWidth() == 0 || getHeight() == 0) return;
        float scale = Math.max((float)getWidth()/previewW, (float)getHeight()/previewH);
        Matrix transform = new Matrix();
        transform.setScale(previewW*scale/getWidth(), previewH*scale/getHeight(),
                getWidth()/2f, getHeight()/2f);
        setTransform(transform);
    }

    boolean take(float[] window) {
        if (previewW == 0 || !wanted) return false;
        int token = generation;
        float[] guide = CardFraming.inPicture(window,getWidth(),getHeight(),previewW,previewH,
                pictureW,pictureH,mirrored);
        worker.post(() -> {
            if (token != generation || camera == null) return;
            try {
                camera.takePicture(null,null,(data, source) -> {
                    if (source != camera || token != generation) return;
                    File file = null;
                    try {
                        if (data == null || data.length == 0) throw new IOException("Пустой снимок");
                        file = CardPhotograph.newInput(host);
                        try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(data); }
                        File ready = file;
                        ui.post(() -> {
                            if (generation == token) events.captured(ready,guide);
                            else ready.delete();
                        });
                    } catch (IOException | RuntimeException error) {
                        if (file != null) file.delete();
                        fail(token);
                    }
                });
            } catch (RuntimeException error) { fail(token); }
        });
        return true;
    }

    void torch(boolean enabled) {
        int token = generation;
        worker.post(() -> {
            if (token != generation || camera == null) return;
            try {
                Camera.Parameters p = camera.getParameters();
                p.setFlashMode(enabled ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
                camera.setParameters(p);
            } catch (RuntimeException error) { fail(token); }
        });
    }

    private void fail(int token) {
        release();
        ui.post(() -> {
            if (generation != token) return;
            opening = false;
            previewW = 0;
            events.failed();
        });
    }

    private void release() {
        Camera previous = camera;
        camera = null;
        if (previous != null) {
            try { previous.stopPreview(); } catch (RuntimeException ignored) {}
            try { previous.release(); } catch (RuntimeException ignored) {}
        }
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) { openIfReady(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) { fit(); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {}
    @Override public void onDisplayChanged(int id) {
        // A 180° rotation may leave the activity and the surface dimensions unchanged.
        if (wanted && opening && host.getWindowManager().getDefaultDisplay().getDisplayId() == id
                && openingRotation != host.getWindowManager().getDefaultDisplay().getRotation()*90) {
            stopSession();
            openIfReady();
        }
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        stopSession();
        return !worker.post(surface::release);
    }
}
