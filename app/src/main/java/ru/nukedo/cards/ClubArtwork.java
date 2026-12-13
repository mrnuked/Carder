package ru.nukedo.cards;

import android.graphics.Bitmap;
import java.util.Locale;

/** Match particular printed editions. A merchant can issue cards with many different designs. */
final class ClubArtwork {
    static int candidate(String merchant) {
        String name = merchant.trim().toLowerCase(Locale.ROOT);
        if (name.equals("спортмастер") || name.equals("sportmaster")) return R.drawable.club_sportmaster_blue;
        if (name.equals("магнит") || name.equals("magnit")) return R.drawable.club_magnit_red;
        return 0;
    }

    static int match(Bitmap image, int candidate) {
        if (candidate == 0) return 0;
        int w = 96, h = 60;
        Bitmap sample = Bitmap.createScaledBitmap(image, w, h, true);
        int[] pixels = new int[w*h];
        sample.getPixels(pixels, 0, w, 0, 0, w, h);
        if (sample != image) sample.recycle();
        return identify(candidate == R.drawable.club_sportmaster_blue, pixels, w, h);
    }

    static int identify(boolean sports, int[] pixels, int w, int h) {
        int body = 0, light = 0, centralBand = 0, lowerRedWidth = 0;
        int brightLogo = 0, brightCaption = 0, leftRedMark = 0, middleRedMark = 0;
        for (int y=0; y<h; y++) {
            int rowRed = 0;
            for (int x=0; x<w; x++) {
                int c = pixels[y*w+x], r = c>>16&255, g = c>>8&255, b = c&255;
                boolean red = r-g > 30 && r > g*1.35 && r > b*1.25;
                boolean paper = isPaper(c);
                if (sports ? (b-r > 27 && b-g > 8 && b > r*1.22) : red) body++;
                if (paper) light++;
                if (y >= h*.37 && y < h*.61 && x > w*.1 && x < w*.94) {
                    if (paper) centralBand++;
                    if (red && x < w*.28) leftRedMark++;
                    if (red && x > w*.46 && x < w*.63) middleRedMark++;
                }
                if (red) rowRed++;
                if (paper && x > w*.49 && x < w*.95 && y > h*.12 && y < h*.85) brightLogo++;
                if (paper && x > w*.08 && x < w*.44 && y > h*.1 && y < h*.46) brightCaption++;
            }
            if (y >= h*.77) lowerRedWidth = Math.max(lowerRedWidth,rowRed);
        }
        int area = w*h;
        if (sports && body > area*.43 && centralBand > area*.018 && leftRedMark >= 2 && middleRedMark >= 2
                && lowerRedWidth > w*.29)
            return R.drawable.club_sportmaster_blue;
        if (!sports && body > area*.53 && brightLogo > area*.074 && brightCaption > area*.004
                && brightLogo > light*.55 && light < area*.34 && hasBracket(pixels,w,h))
            return R.drawable.club_magnit_red;
        return 0;
    }

    // Sample both brackets, the centre stroke and the two red counters of the vintage red edition.
    private static final float[] MARK = {.8f,.19f, .54f,.44f, .66f,.53f, .91f,.59f, .62f,.77f, .8f,.31f, .75f,.91f};
    private static boolean hasBracket(int[] pixels,int w,int h) {
        int hits = 0;
        for (int i=0; i<MARK.length; i+=2) {
            int x = Math.round(MARK[i]*w), y = Math.round(MARK[i+1]*h), light = 0;
            for (int j=-1;j<=1;j++) for (int k=-1;k<=1;k++)
                if (isPaper(pixels[(y+j)*w+x+k])) light++;
            if (i<10 ? light >= 3 : light < 3) hits++;
        }
        return hits >= 6;
    }

    private static boolean isPaper(int c) {
        int r = c>>16&255, g = c>>8&255, b = c&255;
        return r > 154 && g > 147 && b > 133 && Math.max(r,Math.max(b,g))-Math.min(r,Math.min(b,g)) < 66;
    }
    private ClubArtwork() {}
}
