package ru.nukedo.cards;

import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.MeteringRectangle;
import android.os.Build;
import android.util.Size;
import java.util.Collections;

/** Shared controls for preview, AF triggers and JPEG: the saved image uses the same lens and zoom. */
final class StillCameraRequests {
    final CameraLens lens;
    final Size preview;
    final int rotation;
    float zoom, focus;
    boolean torch;
    float[] touch;
    private final int idleAf, scanningAf;

    StillCameraRequests(CameraLens lens, Size preview, int screenDegrees, float zoom, float focus) {
        this.lens = lens;
        this.preview = preview;
        this.zoom = clamp(zoom,lens.minZoom,lens.maxZoom);
        this.focus = focus < 0 || lens.maxFocus <= 0 ? -1 : clamp(focus,0,lens.maxFocus);
        Integer orientation = lens.characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
        rotation = ((orientation == null ? 0 : orientation) + (lens.front ? screenDegrees : -screenDegrees) + 360) % 360;
        idleAf = first(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                CaptureRequest.CONTROL_AF_MODE_AUTO, CaptureRequest.CONTROL_AF_MODE_MACRO);
        scanningAf = first(CaptureRequest.CONTROL_AF_MODE_AUTO,CaptureRequest.CONTROL_AF_MODE_MACRO,idleAf);
    }

    private int first(int... preferred) {
        for (int mode : preferred) if (lens.supportsAfMode(mode)) return mode;
        return CaptureRequest.CONTROL_AF_MODE_OFF;
    }

    static float clamp(float value,float min,float max) { return Math.max(min,Math.min(max,value)); }

    CaptureRequest.Builder request(CameraDevice device, boolean still, boolean scanning, int trigger) throws CameraAccessException {
        int template = still ? CameraDevice.TEMPLATE_STILL_CAPTURE : CameraDevice.TEMPLATE_PREVIEW;
        CaptureRequest.Builder b;
        if (Build.VERSION.SDK_INT >= 28 && lens.physicalId != null)
            b = device.createCaptureRequest(template, Collections.singleton(lens.physicalId));
        else b = device.createCaptureRequest(template);
        // Leave devices without a focuser at their template defaults (including EDOF-only cameras).
        if (lens.tapFocus || lens.maxFocus > 0) {
            setControl(b,CaptureRequest.CONTROL_AF_MODE,focus >= 0 ? CaptureRequest.CONTROL_AF_MODE_OFF : scanning ? scanningAf : idleAf);
            if (focus >= 0) setControl(b,CaptureRequest.LENS_FOCUS_DISTANCE,focus);
            else if (lens.tapFocus) setControl(b,CaptureRequest.CONTROL_AF_TRIGGER,trigger);
        }
        if (lens.torch) b.set(CaptureRequest.FLASH_MODE,torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
        if (Build.VERSION.SDK_INT >= 30 && lens.zoomRatio) setControl(b,CaptureRequest.CONTROL_ZOOM_RATIO,zoom);
        Rect active = lens.characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (Build.VERSION.SDK_INT >= 28 && Integer.valueOf(0).equals(b.get(CaptureRequest.DISTORTION_CORRECTION_MODE))) {
            Rect uncorrected = lens.characteristics.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE);
            if (uncorrected != null) active = uncorrected;
        }
        if (active != null) {
            Rect crop = active;
            if (!lens.zoomRatio && !lens.softwareZoom && zoom > 1) {
                int width = Math.max(1,Math.round(active.width()/zoom)), height = Math.max(1,Math.round(active.height()/zoom));
                int left = active.left + (active.width()-width)/2, top = active.top + (active.height()-height)/2;
                crop = new Rect(left,top,left+width,top+height);
                setControl(b,CaptureRequest.SCALER_CROP_REGION,crop);
            }
            if (touch != null && focus < 0) {
                MeteringRectangle[] area = {meter(crop,touch[0],touch[1])};
                area(b,CaptureRequest.CONTROL_AF_REGIONS,CameraCharacteristics.CONTROL_MAX_REGIONS_AF,area);
                area(b,CaptureRequest.CONTROL_AE_REGIONS,CameraCharacteristics.CONTROL_MAX_REGIONS_AE,area);
            }
        }
        if (still) {
            b.set(CaptureRequest.JPEG_ORIENTATION,rotation);
            b.set(CaptureRequest.JPEG_QUALITY,(byte)94);
        }
        return b;
    }

    private <T> void setControl(CaptureRequest.Builder builder,CaptureRequest.Key<T> key,T value) {
        if (Build.VERSION.SDK_INT >= 28 && lens.canOverride(key)) builder.setPhysicalCameraKey(key,value,lens.physicalId);
        else builder.set(key,value);
    }

    private void area(CaptureRequest.Builder b,CaptureRequest.Key<MeteringRectangle[]> key,
                      CameraCharacteristics.Key<Integer> capability,MeteringRectangle[] area) {
        Integer n = lens.characteristics.get(capability);
        if (n != null && n > 0 && (lens.physicalId == null || lens.canOverride(key))) setControl(b,key,area);
    }

    private MeteringRectangle meter(Rect crop,float x,float y) {
        // Streams with a different aspect ratio use a centre crop of the zoomed field of view.
        float pw = preview.getWidth(), ph = preview.getHeight();
        float scale = Math.min(crop.width()/pw,crop.height()/ph);
        float w = pw*scale,h = ph*scale;
        int size = Math.max(1,Math.round(Math.min(w,h)*.12f));
        int left = (int)clamp(Math.round(crop.exactCenterX()+(x-.5f)*w-size*.5f),crop.left,crop.right-size);
        int top = (int)clamp(Math.round(crop.exactCenterY()+(y-.5f)*h-size*.5f),crop.top,crop.bottom-size);
        return new MeteringRectangle(left,top,size,size,MeteringRectangle.METERING_WEIGHT_MAX);
    }
}
