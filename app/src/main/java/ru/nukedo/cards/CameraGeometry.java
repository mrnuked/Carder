package ru.nukedo.cards;

/** Coordinates in the sensor's unrotated preview, starting at an on-screen touch. */
final class CameraGeometry {
    private CameraGeometry() {}

    static float beforeZoom(float coordinate,float extent,float zoom) {
        return extent*.5f+(coordinate-extent*.5f)/zoom;
    }

    static float[] beforeZoom(float[] frame,int w,int h,float zoom) {
        return new float[]{beforeZoom(frame[0],w,zoom),beforeZoom(frame[1],h,zoom),
                beforeZoom(frame[2],w,zoom),beforeZoom(frame[3],h,zoom)};
    }

    static float[] sensorPoint(float x, float y, int viewW, int viewH, int bufferW, int bufferH,
                               int clockwise, boolean mirrored) {
        boolean swap = clockwise % 180 != 0;
        int uprightW = swap ? bufferH : bufferW, uprightH = swap ? bufferW : bufferH;
        float scale = Math.max((float)viewW/uprightW, (float)viewH/uprightH);
        float u = .5f + (x-.5f)*viewW/(uprightW*scale);
        float v = .5f + (y-.5f)*viewH/(uprightH*scale);
        if (mirrored) u = 1-u;
        switch (clockwise) {
            case 90: return new float[]{v, 1-u};
            case 180: return new float[]{1-u, 1-v};
            case 270: return new float[]{1-v, u};
            default: return new float[]{u,v};
        }
    }
}
