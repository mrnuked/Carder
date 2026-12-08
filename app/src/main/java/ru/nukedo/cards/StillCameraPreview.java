package ru.nukedo.cards;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/** Camera2 viewfinder. Device/session callbacks and captures are confined to the camera looper. */
final class StillCameraPreview extends TextureView implements TextureView.SurfaceTextureListener, DisplayManager.DisplayListener {
    interface Events {
        void ready(CameraLens lens,List<CameraLens> choices,float zoom,float focus);
        void failed();
        void captured(File raw,float[] guide);
        void focusResult(boolean success);
    }

    private final Activity host;
    private final Events events;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("CardStillCamera");
    private final Handler worker;
    private final DisplayManager displays;
    private final CameraManager manager;
    private final SharedPreferences preferences;
    private volatile int generation;
    // UI thread: the selected session geometry is published only after preview configuration.
    private boolean wanted, opening;
    private int screenDegrees;
    private float displayZoom = 1;
    private Session shown;
    // Worker thread only. A late callback may close its own device, never another session's.
    private Session current;
    private List<CameraLens> choices;
    private final HashSet<String> rejectedPhysical = new HashSet<>();
    private int pendingOpens;
    private boolean quitting;

    StillCameraPreview(Activity host,Events events) {
        super(host);
        this.host = host;
        this.events = events;
        manager = host.getSystemService(CameraManager.class);
        displays = host.getSystemService(DisplayManager.class);
        preferences = host.getSharedPreferences("card-photo-optics",Context.MODE_PRIVATE);
        thread.start();
        worker = new Handler(thread.getLooper());
        setSurfaceTextureListener(this);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void start() {
        if (!wanted) displays.registerDisplayListener(this,ui);
        wanted = true;
        openIfReady(null);
    }
    void stop() {
        if (wanted) displays.unregisterDisplayListener(this);
        wanted = false;
        stopSession();
    }
    void destroy() {
        stop();
        worker.post(() -> { quitting = true; finishIfClosed(); });
    }
    private void finishIfClosed() { if (quitting && pendingOpens == 0) thread.quitSafely(); }
    private void stopSession() {
        generation++;
        opening = false;
        shown = null;
        worker.post(() -> { if (current != null) current.close(); });
    }
    void select(String key) {
        if (shown != null && shown.lens.key.equals(key)) return;
        stopSession();
        openIfReady(key);
    }
    private void openIfReady(String requested) {
        if (!wanted || opening || !isAvailable() || !thread.isAlive()) return;
        int token = ++generation;
        opening = true;
        screenDegrees = host.getWindowManager().getDefaultDisplay().getRotation()*90;
        final int rotation = screenDegrees;
        final SurfaceTexture texture = getSurfaceTexture();
        worker.post(() -> {
            if (token != generation) return;
            try {
                choices = new ArrayList<>(CameraLens.discover(manager));
                choices.removeIf(lens -> rejectedPhysical.contains(lens.key));
                openChoice(token,texture,rotation,requested == null ? preferences.getString("lens",null) : requested);
            } catch (CameraAccessException | RuntimeException error) { unavailable(token); }
        });
    }
    private void openChoice(int token,SurfaceTexture texture,int degrees,String preferred) {
        if (generation != token) return;
        CameraLens next = null;
        for (CameraLens lens : choices) if (lens.key.equals(preferred)) { next = lens; break; }
        if (next == null && !choices.isEmpty()) next = choices.get(0);
        if (next == null) { unavailable(token); return; }
        current = new Session(token,texture,degrees,next);
        current.open();
    }
    private void unavailable(int token) {
        ui.post(() -> {
            if (token != generation) return;
            shown = null;
            opening = false;
            events.failed();
        });
    }

    private void fit() {
        Session s = shown;
        int w = getWidth(),h = getHeight();
        if (s == null || w == 0 || h == 0) return;
        boolean swap = s.controls.rotation%180 != 0;
        int uprightW = swap ? s.previewSize.getHeight() : s.previewSize.getWidth();
        int uprightH = swap ? s.previewSize.getWidth() : s.previewSize.getHeight();
        float scale = Math.max((float)w/uprightW,(float)h/uprightH)*displayZoom;
        // TextureView already applies sensor orientation and the normal front-camera mirror.
        // Undo the display rotation and undo its default stretch to fill the view.
        boolean displaySwap = s.degrees%180 != 0;
        Matrix matrix = new Matrix();
        matrix.setScale((displaySwap ? uprightH : uprightW)*scale/w,
                (displaySwap ? uprightW : uprightH)*scale/h,w*.5f,h*.5f);
        matrix.postRotate(-s.degrees,w*.5f,h*.5f);
        setTransform(matrix);
    }

    void zoom(float value) {
        Session s = shown;
        if (s == null) return;
        if (s.lens.softwareZoom) {
            displayZoom = StillCameraRequests.clamp(value,s.lens.minZoom,s.lens.maxZoom);
            fit();
        }
        worker.post(() -> { if (s.interactive()) s.zoom(value); });
    }
    void focus(float value) {
        Session s = shown;
        if (s != null) worker.post(() -> { if (s.interactive()) s.focus(value); });
    }
    void focusAt(float x,float y) {
        Session s = shown;
        if (s == null || getWidth() <= 0 || getHeight() <= 0 || !s.lens.tapFocus) return;
        float[] point = CameraGeometry.sensorPoint(CameraGeometry.beforeZoom(x,1,displayZoom),CameraGeometry.beforeZoom(y,1,displayZoom),
                getWidth(),getHeight(),s.previewSize.getWidth(),
                s.previewSize.getHeight(),s.controls.rotation,s.lens.front);
        worker.post(() -> {
            if (!s.interactive()) return;
            s.controls.focus = -1;
            s.controls.touch = point;
            s.trigger(true);
        });
    }
    void torch(boolean enabled) {
        Session s = shown;
        if (s != null) worker.post(() -> {
            if (!s.interactive() || !s.lens.torch) return;
            s.controls.torch = enabled;
            s.updatePreview();
        });
    }
    boolean take(float[] window) {
        Session s = shown;
        if (s == null || !wanted || getWidth() <= 0 || getHeight() <= 0) return false;
        boolean swap = s.controls.rotation%180 != 0;
        int photoW = swap ? s.photoSize.getHeight() : s.photoSize.getWidth();
        int photoH = swap ? s.photoSize.getWidth() : s.photoSize.getHeight();
        Rect active = s.lens.characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        float sensorAspect = (float)photoW/photoH;
        if (active != null && !active.isEmpty()) sensorAspect = swap ? (float)active.height()/active.width() : (float)active.width()/active.height();
        float[] visible = CameraGeometry.beforeZoom(window,getWidth(),getHeight(),displayZoom);
        float[] guide = CardFraming.inPicture(visible,getWidth(),getHeight(),
                swap ? s.previewSize.getHeight() : s.previewSize.getWidth(),swap ? s.previewSize.getWidth() : s.previewSize.getHeight(),
                photoW,photoH,s.lens.front,sensorAspect);
        worker.post(() -> {
            if (!s.interactive()) return;
            s.guide = guide;
            if (s.controls.focus >= 0) s.waitForManualFocus();
            else if (!s.lens.tapFocus || s.locked) s.shoot();
            else if (!s.focusing) s.trigger(false);
            // An AF already in flight will deliver the shutter or time out, even with no metadata.
        });
        return true;
    }

    private final class Session {
        final int token,degrees;
        final SurfaceTexture texture;
        final CameraLens lens;
        CameraDevice device;
        CameraCaptureSession session;
        ImageReader reader;
        Surface surface;
        Size previewSize,photoSize;
        StillCameraRequests controls;
        boolean ready,awaitingOpen,focusing,locked,showFocus,shotSubmitted,delivered;
        volatile boolean closed;
        long manualDeadline;
        int afVersion,busyRetries;
        float[] guide;

        Session(int token,SurfaceTexture texture,int degrees,CameraLens lens) {
            this.token = token; this.texture = texture; this.degrees = degrees; this.lens = lens;
        }
        boolean active() { return current == this && token == generation; }
        boolean interactive() { return active() && ready && guide == null; }

        @SuppressLint("MissingPermission") // CardPhotoActivity requests permission before starting the preview.
        void open() {
            awaitingOpen = true;
            pendingOpens++;
            try {
                manager.openCamera(lens.cameraId,new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice d) {
                        openReturned();
                        if (!active()) { d.close(); return; }
                        device = d;
                        try { configure(); } catch (CameraAccessException | RuntimeException ex) { failed(); }
                    }
                    @Override public void onDisconnected(CameraDevice d) { error(d,false); }
                    @Override public void onError(CameraDevice d,int code) {
                        error(d,code == ERROR_CAMERA_IN_USE || code == ERROR_MAX_CAMERAS_IN_USE);
                    }
                    private void error(CameraDevice d,boolean busy) {
                        openReturned();
                        if (d != device) d.close();
                        if (active() && !(busy && retryBusy())) failed();
                    }
                },worker);
            } catch (CameraAccessException ex) {
                openReturned();
                boolean busy = ex.getReason() == CameraAccessException.CAMERA_IN_USE ||
                        ex.getReason() == CameraAccessException.MAX_CAMERAS_IN_USE;
                if (!(busy && retryBusy())) failed();
            } catch (RuntimeException ex) { openReturned(); failed(); }
        }
        boolean retryBusy() {
            if (device != null || busyRetries >= 2) return false;
            busyRetries++;
            worker.postDelayed(() -> { if (active()) open(); },busyRetries*300L);
            return true;
        }
        void openReturned() {
            if (awaitingOpen) { awaitingOpen = false; pendingOpens--; finishIfClosed(); }
        }

        void configure() throws CameraAccessException {
            StreamConfigurationMap map = lens.characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IllegalStateException("Missing streams");
            photoSize = bestSize(map.getOutputSizes(ImageFormat.JPEG),null);
            previewSize = bestSize(map.getOutputSizes(SurfaceTexture.class),photoSize);
            controls = new StillCameraRequests(lens,previewSize,degrees,preferences.getFloat("zoom:"+lens.key,1),
                    preferences.getFloat("focus:"+lens.key,-1));
            texture.setDefaultBufferSize(previewSize.getWidth(),previewSize.getHeight());
            surface = new Surface(texture);
            reader = ImageReader.newInstance(photoSize.getWidth(),photoSize.getHeight(),ImageFormat.JPEG,2);
            reader.setOnImageAvailableListener(this::receive,worker);
            CameraCaptureSession.StateCallback callback = new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession configured) {
                    if (!active()) { configured.close(); return; }
                    session = configured;
                    try { repeat(); } catch (CameraAccessException | RuntimeException ex) { failed(); return; }
                    manualDeadline = SystemClock.elapsedRealtime()+500;
                    worker.postDelayed(() -> { if (active() && !ready) failed(); },5000);
                }
                @Override public void onConfigureFailed(CameraCaptureSession bad) {
                    bad.close();
                    if (active()) failed();
                }
            };
            if (Build.VERSION.SDK_INT >= 28 && lens.physicalId != null) {
                OutputConfiguration live = new OutputConfiguration(surface), jpeg = new OutputConfiguration(reader.getSurface());
                live.setPhysicalCameraId(lens.physicalId);
                jpeg.setPhysicalCameraId(lens.physicalId);
                device.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                        Arrays.asList(live,jpeg),worker::post,callback));
            } else device.createCaptureSession(Arrays.asList(surface,reader.getSurface()),callback,worker);
        }

        CaptureRequest previewRequest(int trigger) throws CameraAccessException {
            CaptureRequest.Builder b = controls.request(device,false,focusing || locked,trigger);
            b.addTarget(surface);
            b.setTag(afVersion);
            return b.build();
        }
        final CameraCaptureSession.CaptureCallback autofocus = new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession source,CaptureRequest req,TotalCaptureResult result) {
                if (!active()) return;
                if (!ready) {
                    ready = true;
                    preferences.edit().putString("lens",lens.key).apply();
                    List<CameraLens> available = Collections.unmodifiableList(new ArrayList<>(choices));
                    ui.post(() -> {
                        if (token != generation || closed) return;
                        shown = Session.this;
                        displayZoom = lens.softwareZoom ? controls.zoom : 1;
                        fit();
                        events.ready(lens,available,controls.zoom,controls.focus);
                    });
                }
                if (!Integer.valueOf(afVersion).equals(req.getTag())) return;
                CaptureResult metadata = result;
                if (Build.VERSION.SDK_INT >= 28 && lens.physicalId != null) {
                    CaptureResult physical = result.getPhysicalCameraResults().get(lens.physicalId);
                    if (physical != null) metadata = physical;
                }
                if (controls.focus >= 0 && manualDeadline > 0) {
                    Float distance = metadata.get(CaptureResult.LENS_FOCUS_DISTANCE);
                    Integer state = metadata.get(CaptureResult.LENS_STATE);
                    if (Integer.valueOf(CaptureResult.LENS_STATE_STATIONARY).equals(state) && distance != null &&
                            Math.abs(distance-controls.focus) <= Math.max(.02f,controls.focus*.05f)) {
                        manualDeadline = 0;
                        if (guide != null) shoot();
                    }
                }
                if (!focusing) return;
                Integer state = metadata.get(CaptureResult.CONTROL_AF_STATE);
                if (state == null) return;
                if (state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED) finishFocus(true);
                else if (state == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) finishFocus(false);
            }
        };
        void waitForManualFocus() {
            long remaining = manualDeadline-SystemClock.elapsedRealtime();
            if (remaining <= 0) shoot();
            else worker.postDelayed(() -> { if (active() && guide != null) shoot(); },remaining);
        }
        void repeat() throws CameraAccessException {
            session.setRepeatingRequest(previewRequest(CaptureRequest.CONTROL_AF_TRIGGER_IDLE),autofocus,worker);
        }
        void updatePreview() {
            try { repeat(); } catch (CameraAccessException | RuntimeException ex) { failed(); }
        }
        void cancelFocus() throws CameraAccessException {
            afVersion++;
            if (focusing || locked) {
                session.capture(previewRequest(CaptureRequest.CONTROL_AF_TRIGGER_CANCEL),null,worker);
                focusing = locked = false;
            }
        }
        void zoom(float value) {
            float z = StillCameraRequests.clamp(value,lens.minZoom,lens.maxZoom);
            if (controls.zoom == z) return;
            try {
                cancelFocus();
                controls.zoom = z;
                controls.touch = null;
                repeat();
            } catch (CameraAccessException | RuntimeException ex) { failed(); }
        }
        void focus(float value) {
            float distance = value < 0 || lens.maxFocus <= 0 ? -1 : StillCameraRequests.clamp(value,0,lens.maxFocus);
            try {
                cancelFocus();
                controls.touch = null;
                controls.focus = distance;
                manualDeadline = SystemClock.elapsedRealtime()+500;
                repeat();
            } catch (CameraAccessException | RuntimeException ex) { failed(); }
        }
        void trigger(boolean show) {
            try {
                cancelFocus();
                focusing = true;
                showFocus = show;
                session.capture(previewRequest(CaptureRequest.CONTROL_AF_TRIGGER_START),autofocus,worker);
                repeat();
                int seq = afVersion;
                worker.postDelayed(() -> { if (active() && focusing && seq == afVersion) finishFocus(false); },1500);
            } catch (CameraAccessException | RuntimeException ex) {
                focusing = false;
                if (guide != null) shoot();
                else if (active()) { reportFocus(false); updatePreview(); }
            }
        }
        void reportFocus(boolean success) { ui.post(() -> { if (token == generation) events.focusResult(success); }); }
        void finishFocus(boolean success) {
            focusing = false;
            // Keep the scan's AF mode until the JPEG completes, even after an unsuccessful scan.
            locked = true;
            if (showFocus) reportFocus(success);
            if (guide != null) { shoot(); return; }
            int seq = afVersion;
            worker.postDelayed(() -> {
                if (!interactive() || afVersion != seq) return;
                try { cancelFocus(); controls.touch = null; repeat(); }
                catch (CameraAccessException | RuntimeException ex) { failed(); }
            },success ? 3200 : 350);
        }
        void shoot() {
            if (!active() || shotSubmitted) return;
            shotSubmitted = true;
            try {
                CaptureRequest.Builder b = controls.request(device,true,locked,CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
                b.addTarget(reader.getSurface());
                session.capture(b.build(),new CameraCaptureSession.CaptureCallback() {
                    @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest req,CaptureFailure failure) {
                        if (active()) failed();
                    }
                },worker);
                // Some physical modules advertise JPEG but never return it for this stream pair.
                worker.postDelayed(() -> { if (active() && !delivered) failed(); },4500);
            } catch (CameraAccessException | RuntimeException ex) { failed(); }
        }
        void receive(ImageReader source) {
            if (!active() || source != reader) return;
            File raw = null;
            try (Image image = source.acquireNextImage()) {
                if (image == null || !shotSubmitted || guide == null) return;
                ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                if (!buffer.hasRemaining()) throw new IOException("Пустой снимок");
                raw = CardPhotograph.newInput(host);
                try (FileOutputStream stream = new FileOutputStream(raw)) {
                    while (buffer.hasRemaining()) stream.getChannel().write(buffer);
                }
                File saved = raw;
                float[] bounds = guide;
                delivered = true;
                ui.post(() -> { if (token == generation && !closed) events.captured(saved,bounds); else saved.delete(); });
            } catch (IOException | RuntimeException ex) {
                if (raw != null) raw.delete();
                failed();
            }
        }
        void failed() {
            if (!active()) return;
            if (lens.physicalId != null) rejectedPhysical.add(lens.key);
            if (ready) {
                // Reset the shutter and its UI timeout before trying the next camera. No automatic photo.
                ui.post(() -> { if (token == generation) { shown = null; events.failed(); } });
            }
            ready = false;  // A driver may have failed precisely because of its last custom request.
            close();
            preferences.edit().remove("zoom:"+lens.key).remove("focus:"+lens.key).apply();
            choices.remove(lens);
            openChoice(token,texture,degrees,lens.physicalId == null ? preferences.getString("lens",null) : lens.cameraId);
        }
        void close() {
            closed = true;
            if (ready) preferences.edit().putFloat("zoom:"+lens.key,controls.zoom)
                    .putFloat("focus:"+lens.key,controls.focus).apply();
            if (current == this) current = null;
            if (session != null) { session.close(); session = null; }
            if (device != null) { device.close(); device = null; }
            if (reader != null) { reader.close(); reader = null; }
            if (surface != null) { surface.release(); surface = null; }
        }
    }

    private static Size bestSize(Size[] sizes,Size photo) {
        Size best = null;
        double bestScore = Double.MAX_VALUE;
        if (sizes != null) for (Size s : sizes) {
            long area = (long)s.getWidth()*s.getHeight();
            double score = Math.abs(Math.log(area/(photo == null ? 6_000_000.0 : 1_000_000.0)));
            if (photo != null) {
                double aspect = (double)s.getWidth()*photo.getHeight()/(s.getHeight()*photo.getWidth());
                score += 30*Math.abs(Math.log(aspect));
                if (area > 1920*1080) score += 50;
            }
            if (score < bestScore) { bestScore = score; best = s; }
        }
        if (best == null) throw new IllegalStateException("Нет размеров потока камеры");
        return best;
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int w,int h) { openIfReady(null); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int w,int h) { fit(); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {}
    @Override public void onDisplayChanged(int id) {
        if (wanted && opening && host.getWindowManager().getDefaultDisplay().getDisplayId() == id &&
                screenDegrees != host.getWindowManager().getDefaultDisplay().getRotation()*90) {
            stopSession(); openIfReady(null);
        }
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        stopSession();
        return !worker.post(texture::release);
    }
}
