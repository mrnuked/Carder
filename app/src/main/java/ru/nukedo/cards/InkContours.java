package ru.nukedo.cards;

import java.util.Arrays;

/** Polygonise an indexed print. Clockwise outlines and counter-clockwise holes share an ink path. */
final class InkContours {
    interface Painter {
        void begin(int color);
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
            for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
                int p = y*w+x, v = y*stride+x;
                if (pixels[p] != ink) continue;
                if (y==0 || pixels[p-w]!=ink) edges[v] |= 1;
                if (x==w-1 || pixels[p+1]!=ink) edges[v+1] |= 2;
                if (y==h-1 || pixels[p+w]!=ink) edges[v+stride+1] |= 4;
                if (x==0 || pixels[p-1]!=ink) edges[v+stride] |= 8;
            }
            painter.begin(ink);
            for (int v=0;v<edges.length;v++) while (edges[v] != 0) {
                ring.read(edges,v);
                painter.loop(ring.points,ring.length,stride);
            }
            painter.fill();
        }
    }

    private static final class Ring {
        final int stride;
        final int[] delta;
        int[] points = new int[256], ranges = new int[512];
        boolean[] keep = new boolean[256];
        int length;
        Ring(int stride) {
            this.stride = stride;
            delta = new int[]{1,stride,-1,-stride};
        }
        void read(byte[] edges,int start) {
            int v=start, direction=Integer.numberOfTrailingZeros(edges[v]), previous=-1;
            length=0;
            do {
                if (previous != direction) append(v);
                edges[v] &= ~(1<<direction);
                v += delta[direction];
                previous = direction;
                if (v == start) break;
                // At a diagonal contact the right turn keeps one connected region on the right.
                int next = (direction+1)&3;
                while ((edges[v] & (1<<next)) == 0) next=(next+3)&3;
                direction = next;
            } while (true);
            if (length<8) return;
            append(start);
            int opposite=1, far=0, x0=start%stride, y0=start/stride;
            for (int i=1;i<length-1;i++) {
                int dx=points[i]%stride-x0, dy=points[i]/stride-y0, d=dx*dx+dy*dy;
                if (d>far) { far=d; opposite=i; }
            }
            Arrays.fill(keep,0,length,false);
            keep[0]=true;
            keep[opposite]=true;
            simplify(0,opposite);
            simplify(opposite,length-1);
            int used=0;
            for (int i=0;i<length-1;i++) if (keep[i]) points[used++]=points[i];
            length=used;
        }
        private void append(int v) {
            if (length == points.length) {
                points=Arrays.copyOf(points,length*2);
                keep=new boolean[points.length];
                ranges=new int[points.length*2];
            }
            points[length++]=v;
        }
        // Iterative Ramer-Douglas-Peucker. Keep edges within three quarters of one input pixel.
        private void simplify(int start,int end) {
            int queued=2;
            ranges[0]=start; ranges[1]=end;
            while (queued>0) {
                int b=ranges[--queued], a=ranges[--queued];
                int ax=points[a]%stride, ay=points[a]/stride;
                int dx=points[b]%stride-ax, dy=points[b]/stride-ay;
                int n=dx*dx+dy*dy;
                double max=.75*.75;
                int split=-1;
                for (int i=a+1;i<b;i++) {
                    int px=points[i]%stride-ax, py=points[i]/stride-ay;
                    double t=n==0 ? 0 : Math.max(0,Math.min(1,(double)(px*dx+py*dy)/n));
                    double ex=px-t*dx, ey=py-t*dy, d=ex*ex+ey*ey;
                    if (d>max) { max=d; split=i; }
                }
                if (split<0) continue;
                keep[split]=true;
                ranges[queued++]=a; ranges[queued++]=split;
                ranges[queued++]=split; ranges[queued++]=b;
            }
        }
    }

    private InkContours() {}
}
