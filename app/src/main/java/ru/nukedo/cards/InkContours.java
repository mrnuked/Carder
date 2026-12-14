package ru.nukedo.cards;

import java.util.Arrays;

/** Trace an indexed print. Clockwise outlines and counter-clockwise holes share an ink path. */
final class InkContours {
    interface Painter {
        void begin(int color);
        default void sharedEdge() {}
        void loop(int[] points, int count, int stride);
        void fill();
    }

    static void draw(int[] pixels, int w, int h, Painter painter) {
        draw(pixels,w,h,0,painter);
    }

    static void draw(int[] pixels, int w, int h, int background, Painter painter) {
        int[] inks = new int[16];
        int colors = 0;
        for (int c : pixels) {
            if (c == background) continue;
            int i = 0;
            while (i < colors && inks[i] != c) i++;
            if (i == colors) {
                if (colors == inks.length) throw new IllegalArgumentException("Too many inks");
                inks[colors++] = c;
            }
        }
        int stride = w+1;
        byte[] edges = new byte[stride*(h+1)];
        Ring ring = new Ring(stride);
        for (int k = 0; k < colors; k++) {
            int ink = inks[k];
            int shared=0, area=0;
            for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                int p = y*w+x, v = y*stride+x;
                if (pixels[p] != ink) continue;
                area++;
                if (y==0 || pixels[p-w]!=ink) edges[v] |= 1;
                if (x==w-1 || pixels[p+1]!=ink) edges[v+1] |= 2;
                if (y==h-1 || pixels[p+w]!=ink) edges[v+stride+1] |= 4;
                if (x==0 || pixels[p-1]!=ink) edges[v+stride] |= 8;
                if (y>0 && pixels[p-w]!=ink && pixels[p-w]!=background) shared++;
                if (x>0 && pixels[p-1]!=ink && pixels[p-1]!=background) shared++;
                if (y<h-1 && pixels[p+w]!=ink && pixels[p+w]!=background) shared++;
                if (x<w-1 && pixels[p+1]!=ink && pixels[p+1]!=background) shared++;
            }
            painter.begin(ink);
            if (shared>32 && area>pixels.length/30) painter.sharedEdge();
            for (int v=0;v<edges.length;v++) while (edges[v] != 0) {
                ring.read(edges,v);
                painter.loop(ring.points,ring.length,stride);
            }
            painter.fill();
        }
    }

    private static final class Ring {
        final int[] delta;
        int[] points = new int[256];
        int length;
        Ring(int stride) {
            delta = new int[]{1,stride,-1,-stride};
        }

        // Retain every sample until the fitter can measure the original colour transition.
        void read(byte[] edges,int start) {
            int v=start, direction=Integer.numberOfTrailingZeros(edges[v]);
            length=0;
            do {
                if (length==points.length) points=Arrays.copyOf(points,length*2);
                points[length++]=v;
                edges[v] &= ~(1<<direction);
                v += delta[direction];
                if (v == start) break;
                // At a diagonal contact the right turn keeps one connected region on the right.
                int next = (direction+1)&3;
                while ((edges[v] & (1<<next)) == 0) next=(next+3)&3;
                direction = next;
            } while (true);
        }
    }

    private InkContours() {}
}
