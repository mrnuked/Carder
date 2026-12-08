package ru.nukedo.cards;

import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.util.Range;
import android.util.Size;
import android.util.SizeF;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** One way to obtain both a live view and a photograph. A physical output is opened via its parent. */
final class CameraLens {
    final String key, label, cameraId, physicalId;
    final CameraCharacteristics characteristics, deviceCharacteristics;
    final float minZoom, maxZoom, maxFocus;
    final boolean tapFocus, torch, zoomRatio, softwareZoom, front;
    private final List<CaptureRequest.Key<?>> overrides;
    private final int[] afModes, deviceAfModes;
    private final int priority;

    static List<CameraLens> discover(CameraManager manager) throws CameraAccessException {
        List<CameraLens> lenses = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<String> included = new HashSet<>();
        List<String> devices = Arrays.asList(manager.getCameraIdList());
        // A public physical camera supports direct requests and must appear only once.
        for (String id : devices) {
            try {
                CameraCharacteristics info = manager.getCameraCharacteristics(id);
                if (canPhotograph(info)) {
                    lenses.add(new CameraLens(id, null, info, info, names));
                    included.add(id);
                }
            } catch (IllegalArgumentException | CameraAccessException | SecurityException unavailable) {
                // Skip individually restricted or disconnected cameras while keeping other choices.
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            List<CameraLens> parents = new ArrayList<>(lenses);
            for (CameraLens parent : parents) {
                List<String> physicalIds = new ArrayList<>(parent.characteristics.getPhysicalCameraIds());
                Collections.sort(physicalIds);
                for (String id : physicalIds) {
                    if (included.contains(id)) continue;
                    try {
                        CameraCharacteristics info = manager.getCameraCharacteristics(id);
                        if (canPhotograph(info)) {
                            lenses.add(new CameraLens(parent.cameraId, id, parent.characteristics, info, names));
                            included.add(id);
                        }
                    } catch (IllegalArgumentException | CameraAccessException | SecurityException unavailable) {
                        // Hidden physical characteristics are only guaranteed to be queryable from API 29.
                    }
                }
            }
        }
        // A stable sort preserves the platform's order for otherwise equivalent devices.
        lenses.sort(Comparator.comparingInt(lens -> lens.priority));
        return Collections.unmodifiableList(lenses);
    }

    private CameraLens(String cameraId, String physicalId, CameraCharacteristics device,
                       CameraCharacteristics info, Set<String> names) {
        this.cameraId = cameraId;
        this.physicalId = physicalId;
        this.key = physicalId == null ? cameraId : cameraId + "/" + physicalId;
        characteristics = info;
        deviceCharacteristics = device;
        boolean pinned = physicalId != null;
        boolean logical = !pinned && Build.VERSION.SDK_INT >= 28 && !device.getPhysicalCameraIds().isEmpty();
        overrides = pinned && Build.VERSION.SDK_INT >= 28 ? device.getAvailablePhysicalCameraRequestKeys() : null;
        List<CaptureRequest.Key<?>> keys = device.getAvailableCaptureRequestKeys();

        Integer facing = info.get(CameraCharacteristics.LENS_FACING);
        front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
        boolean back = facing != null && facing == CameraCharacteristics.LENS_FACING_BACK;
        afModes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        deviceAfModes = device.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        tapFocus = keys.contains(CaptureRequest.CONTROL_AF_TRIGGER)
                && (supportsAfMode(CaptureRequest.CONTROL_AF_MODE_AUTO)
                    || supportsAfMode(CaptureRequest.CONTROL_AF_MODE_MACRO)
                    || supportsAfMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    || supportsAfMode(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO));
        torch = Boolean.TRUE.equals(device.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))
                && keys.contains(CaptureRequest.FLASH_MODE)
                && (!pinned || Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)));
        Float near = info.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        boolean manual = supportsAfMode(CaptureRequest.CONTROL_AF_MODE_OFF)
                && keys.contains(CaptureRequest.LENS_FOCUS_DISTANCE)
                && (!pinned || (canOverride(CaptureRequest.CONTROL_AF_MODE)
                                && canOverride(CaptureRequest.LENS_FOCUS_DISTANCE)));
        maxFocus = manual && near != null && Float.isFinite(near) && near > 0 ? near : 0;

        Range<Float> ratio = null;
        if (!pinned && Build.VERSION.SDK_INT >= 30 && keys.contains(CaptureRequest.CONTROL_ZOOM_RATIO))
            ratio = info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        zoomRatio = ratio != null && ratio.getLower() > 0 && ratio.contains(1f)
                && Float.isFinite(ratio.getUpper()) && ratio.getLower() < ratio.getUpper();
        Float cropLimit = info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        boolean canCrop = pinned ? canOverride(CaptureRequest.SCALER_CROP_REGION)
                : keys.contains(CaptureRequest.SCALER_CROP_REGION);
        minZoom = zoomRatio ? ratio.getLower() : 1f;
        float nativeMax = zoomRatio ? ratio.getUpper()
                : canCrop && cropLimit != null && Float.isFinite(cropLimit) ? Math.max(1f, cropLimit) : 1f;
        softwareZoom = minZoom == 1f && nativeMax == 1f;
        maxZoom = softwareZoom ? 2f : nativeMax;

        float[] focals = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        float focal = focals != null && focals.length > 0 ? focals[0] : 0;
        SizeF sensor = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        double sensorWidth = sensor == null ? 0 : Math.max(sensor.getWidth(), sensor.getHeight());
        double equiv = sensorWidth > 0 ? 36.0 * focal / sensorWidth : 0;
        priority = preference(back, front, tapFocus, logical, pinned, equiv);
        String base = back ? "Задняя" : front ? "Передняя" : "Внешняя камера";
        if (logical) base += " · авто";
        else if (focal > 0 && Float.isFinite(focal)) {
            NumberFormat number = NumberFormat.getNumberInstance(new Locale("ru"));
            number.setMaximumFractionDigits(2);
            base += " · " + number.format(focal) + " мм";
        }
        String unique = base;
        for (int n = 2; !names.add(unique); n++) unique = base + " (" + n + ")";
        label = unique;
    }

    boolean canOverride(CaptureRequest.Key<?> key) {
        return overrides != null && overrides.contains(key);
    }

    boolean supportsAfMode(int mode) {
        return contains(afModes, mode) && (physicalId == null || canOverride(CaptureRequest.CONTROL_AF_MODE)
                || contains(deviceAfModes, mode));
    }

    static int preference(boolean back, boolean front, boolean autoFocus, boolean logical,
                          boolean pinned, double equivalentFocal) {
        int facing = back ? 0 : front ? 100 : 200;
        // Prefer an autofocusing rear logical camera; otherwise a normal field of view suits cards.
        int field = equivalentFocal <= 0 ? 5 : equivalentFocal >= 20 && equivalentFocal <= 55 ? 0 : 8;
        return facing + (autoFocus ? 0 : 40) + (logical ? 0 : 10) + field + (pinned ? 1 : 0);
    }

    private static boolean canPhotograph(CameraCharacteristics info) {
        StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return false;
        Size[] jpeg = map.getOutputSizes(ImageFormat.JPEG);
        Size[] preview = map.getOutputSizes(SurfaceTexture.class);
        return jpeg != null && jpeg.length > 0 && preview != null && preview.length > 0;
    }

    private static boolean contains(int[] modes, int target) {
        if (modes != null) for (int mode : modes) if (mode == target) return true;
        return false;
    }
}
