package ru.nukedo.cards;

/** Maps the opening in the live, centre-cropped preview to an upright JPEG from the same lens. */
final class CardFraming {
    private CardFraming() {}

    static float[] inPicture(float[] window, int viewW, int viewH, int previewW, int previewH,
                             int photoW, int photoH, boolean mirrored) {
        float cover = Math.max((float)viewW / previewW, (float)viewH / previewH);
        float shownW = previewW * cover;
        float shownH = previewH * cover;
        float cropX = (shownW - viewW) / 2;
        float cropY = (shownH - viewH) / 2;
        // If a driver offers no matching sizes, the narrower aspect uses a central sensor crop.
        float ratio = ((float)previewW / previewH) / ((float)photoW / photoH);
        float fieldW = Math.min(1, ratio);
        float fieldH = Math.min(1, 1 / ratio);
        float[] result = new float[4];
        for (int i = 0; i < 4; i += 2) {
            result[i] = .5f + ((window[i] + cropX) / shownW - .5f) * fieldW;
            result[i+1] = .5f + ((window[i+1] + cropY) / shownH - .5f) * fieldH;
        }
        if (mirrored) {
            float left = result[0];
            result[0] = 1 - result[2];
            result[2] = 1 - left;
        }
        return result;
    }

    static float[] quad(float left, float top, float right, float bottom) {
        return new float[]{left,top, right,top, right,bottom, left,bottom};
    }
}
