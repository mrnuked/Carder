package ru.nukedo.cards;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Matrix;
import java.util.Arrays;

/** Repaint a rectified face using inks sampled from that particular card. */
final class FlatArtwork {
    private static final int COLORS = 16;
    private static final int BINS = 32 * 32 * 32;

    static VectorCover trace(Bitmap photo, int limit) {
        int edge=Math.min(limit,Math.max(photo.getWidth(),photo.getHeight()));
        for (;;) {
            VectorCover cover=tryTrace(photo,edge);
            if (cover!=null) return cover;
            edge=Math.max(240,edge*2/3);
        }
    }

    private static VectorCover tryTrace(Bitmap photo, int limit) {
        int w = photo.getWidth(), h = photo.getHeight();
        float scale = Math.min(1f, (float)limit / Math.max(w, h));
        Bitmap sample = Bitmap.createScaledBitmap(photo, Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)), true);
        Bitmap framed = frame(sample);
        if (framed != sample && sample != photo) sample.recycle();
        sample = framed;
        w = sample.getWidth();
        h = sample.getHeight();
        try {
            int[] pixels = new int[w * h];
            sample.getPixels(pixels,0,w,0,0,w,h);
            int baseColor = repaint(pixels, w, h);
            // Retry dense prints at a smaller size after releasing all tracing buffers.
            if (baseColor != 0 && limit > 240 && tooManyEdges(pixels,w)) return null;
            int[] source=null;
            if (baseColor!=0) {
                source=new int[pixels.length];
                sample.getPixels(source,0,w,0,0,w,h);
            }
            return new VectorCover(pixels,source,w,h,baseColor);
        } finally {
            if (sample!=photo) sample.recycle();
        }
    }

    private static boolean tooManyEdges(int[] pixels, int w) {
        int count = 0;
        for (int i=0; i<pixels.length; i++) {
            if (i%w != 0 && pixels[i-1] != pixels[i]) count++;
            if (i >= w && pixels[i-w] != pixels[i]) count++;
            if (count > 48000) return true;
        }
        return false;
    }

    // Older saved faces occasionally include wedges of tabletop. Only reframe a near-full card.
    private static Bitmap frame(Bitmap image) {
        float[] q=CardPhotograph.corners(image);
        if (Arrays.equals(q,CardOutline.whole())) return image;
        if (q[0]>.25 || q[1]>.22 || q[2]<.75 || q[3]>.22 || q[4]<.75 || q[5]<.78
                || q[6]>.25 || q[7]<.78) return image;
        int w=image.getWidth(), h=image.getHeight();
        int[] size=CardOutline.outputSize(q,w,h,Math.max(w,h));
        float[] src=q.clone(), dst={0,0,size[0],0,size[0],size[1],0,size[1]};
        for (int i=0;i<8;i+=2) { src[i]*=w; src[i+1]*=h; }
        Matrix mapping=new Matrix();
        if (!mapping.setPolyToPoly(src,0,dst,0,4)) return image;
        Bitmap flat=Bitmap.createBitmap(size[0],size[1],Bitmap.Config.ARGB_8888);
        new Canvas(flat).drawBitmap(image,mapping,new Paint(Paint.FILTER_BITMAP_FLAG));
        return flat;
    }

    /** Return the opaque background ink, or zero for an uninterrupted four-corner gradient. */
    static int repaint(int[] pixels, int width, int height) {
        if (rebuildGradient(pixels, width, height)) return 0;
        evenLighting(pixels,width,height);
        int[] hist = new int[BINS];
        int[] smooth = new int[pixels.length];
        // A small range filter removes JPEG speckle and sensor grain without crossing letter outlines.
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int c = pixels[i];
                int r = red(c) * 2, g = green(c) * 2, b = blue(c) * 2, weight = 2;
                for (int yy = Math.max(0, y - 1); yy <= Math.min(height - 1, y + 1); yy++) {
                    for (int xx = Math.max(0, x - 1); xx <= Math.min(width - 1, x + 1); xx++) {
                        int neighbor = pixels[yy * width + xx];
                        if (distance(c, neighbor) <= 1650) {
                            r += red(neighbor); g += green(neighbor); b += blue(neighbor); weight++;
                        }
                    }
                }
                smooth[i] = rgb(r / weight, g / weight, b / weight);
            }
        }
        flattenInks(smooth,width,height);
        // Ignore the blended fringe at the junction between two inks when picking the
        // palette. A thin contrasting line may have no interior, so keep local extrema.
        for (int i=0; i<smooth.length; i++) {
            int c = smooth[i];
            boolean boundary = i < width || i >= smooth.length-width || i%width == 0 || i%width == width-1;
            if (boundary || !between(c,smooth[i-1],smooth[i+1]) && !between(c,smooth[i-width],smooth[i+width]))
                hist[bin(c)]++;
        }
        int[] palette = palette(hist);
        int[] mapping = new int[BINS];
        Arrays.fill(mapping,-1);
        byte[] regions = new byte[pixels.length];
        for (int i = 0; i < regions.length; i++) {
            int k = bin(smooth[i]);
            if (mapping[k] < 0) mapping[k] = nearest(representative(k), palette);
            regions[i] = (byte)mapping[k];
        }
        consolidateShades(regions,palette);
        removeFringes(regions,palette,width,height);
        mergeSpeckles(regions, width, height, palette);
        restorePaper(palette,regions);
        int[] counts = new int[palette.length];
        int background = 0;
        for (int i = 0; i < pixels.length; i++) {
            int ink = regions[i];
            pixels[i] = palette[ink];
            if (++counts[ink] > counts[background]) background = ink;
        }
        return palette[background];
    }

    private static boolean between(int c,int a,int b) {
        int contrast = distance(a,b);
        return contrast > 1600 && distance(c,a)+distance(c,b) < contrast*.95f;
    }

    // Resampling and chroma subsampling produce extra inks that follow the outline of a
    // printed shape. Remove a fringe only if it blends two nearby, solid ink regions.
    private static void removeFringes(byte[] labels, int[] inks, int w, int h) {
        int[] cores = new int[inks.length];
        for (int y=1;y<h-1;y++) for (int x=1;x<w-1;x++) {
            int i=y*w+x, k=labels[i];
            if (labels[i-1]==k && labels[i+1]==k && labels[i-w]==k && labels[i+w]==k) cores[k]++;
        }
        int[] totals = new int[inks.length];
        for (byte k : labels) totals[k]++;
        int minimum = Math.max(3, labels.length/12000);
        // A JPEG halo can be quite long but only a pixel or two wide. Look for an
        // interior, not just a high pixel count. Keep independent thin strokes.
        boolean[] solid = new boolean[inks.length];
        int count=0;
        for (int k=0;k<inks.length;k++) {
            solid[k] = cores[k] >= minimum && cores[k]*6 > totals[k];
            if (solid[k]) count++;
        }
        if (count<2 || count==inks.length) return;
        int[] neighbors = new int[inks.length];
        for (int i=0;i<labels.length;i++) {
            int ink = labels[i];
            if (solid[ink]) continue;
            int x = i%w, y = i/w;
            Arrays.fill(neighbors,0);
            for (int yy=Math.max(0,y-3); yy<=Math.min(h-1,y+3); yy++)
                for (int xx=Math.max(0,x-3); xx<=Math.min(w-1,x+3); xx++)
                    neighbors[labels[yy*w+xx]]++;
            int a=-1, b=-1;
            for (int j=0;j<inks.length;j++) {
                if (!solid[j] || neighbors[j]==0) continue;
                if (a<0 || neighbors[j]>neighbors[a]) { b=a; a=j; }
                else if (b<0 || neighbors[j]>neighbors[b]) b=j;
            }
            if (b<0) continue;
            int da=distance(inks[ink],inks[a]), db=distance(inks[ink],inks[b]);
            if (Math.min(da,db)<8800 || between(inks[ink],inks[a],inks[b]) ||
                    totals[ink]<=8 && cores[ink]==0 && neighbors[b]>=8)
                labels[i]=(byte)(da<db ? a : b);
        }
    }

    // Give pale type its paper white back when exposure was measured on a dark background.
    private static void restorePaper(int[] inks, byte[] labels) {
        int pale = 0, dark = 0, r=0, g=0, b=0;
        for (byte index : labels) {
            int c = inks[index];
            if (green(c)<125) dark++;
            if (paper(c)) {
                pale++;
                r+=red(c); g+=green(c); b+=blue(c);
            }
        }
        if (pale < labels.length*.002 || dark < labels.length*.3) return;
        int lift = Math.max(0,248-Math.max(r,Math.max(g,b))/pale);
        int white = rgb(r/pale+lift,g/pale+lift,b/pale+lift);
        for (int i=0;i<inks.length;i++) if (paper(inks[i])) inks[i]=white;
    }

    private static boolean paper(int c) {
        int low = Math.min(red(c),Math.min(green(c),blue(c)));
        return low >= 172 && Math.max(red(c),Math.max(green(c),blue(c)))-low <= 25;
    }

    // A broad printed area can span several palette bins as illumination changes. Follow
    // gently changing pixels before selecting inks, stopping at sharp print boundaries.
    private static void flattenInks(int[] colors, int w, int h) {
        int[] queue = new int[colors.length];
        boolean[] seen = new boolean[colors.length];
        int minimum = Math.max(12,colors.length/4500);
        for (int start=0; start<colors.length; start++) {
            if (seen[start]) continue;
            int count=1, r=0, g=0, b=0;
            queue[0]=start;
            seen[start]=true;
            int low=255, high=0;
            for (int i=0; i<count; i++) {
                int p=queue[i], c=colors[p], x=p%w;
                r+=red(c); g+=green(c); b+=blue(c);
                int tone = (red(c)+2*green(c)+blue(c))/4;
                low=Math.min(low,tone);
                high=Math.max(high,tone);
                for (int d=0; d<4; d++) {
                    if (d==0 && x==0 || d==1 && x==w-1) continue;
                    int delta = d==0 ? -1 : d==1 ? 1 : d==2 ? -w : w;
                    int q=p+delta;
                    if (q<0 || q>=w*h || seen[q] || distance(c,colors[q])>380) continue;
                    // A soft JPEG transition can connect two distinct solid inks through a
                    // chain of similar pixels. Permit changes in light, but not a hue drift.
                    int dr=red(colors[q])-red(colors[start]), dg=green(colors[q])-green(colors[start]);
                    int db=blue(colors[q])-blue(colors[start]);
                    if (Math.max(dr,Math.max(dg,db))-Math.min(dr,Math.min(dg,db))>58) continue;
                    // Across soft, resampled print edges compare one pixel further each way.
                    boolean room = d<2 ? x>0 && x<w-1 && q%w>0 && q%w<w-1
                            : p>=w && p<w*(h-1) && q>=w && q<w*(h-1);
                    if (room && distance(colors[p-delta],colors[q+delta])>1150) continue;
                    seen[q]=true;
                    queue[count++]=q;
                }
            }
            if (count < minimum || high-low > 98) continue;
            int ink = rgb(r/count,g/count,b/count);
            for (int i=0; i<count; i++) colors[queue[i]]=ink;
        }
    }

    /** Rebuild a genuinely uninterrupted, smooth gradient from its four corner colors. */
    private static boolean rebuildGradient(int[] pixels, int w, int h) {
        if (w < 8 || h < 8) return false;
        int tl = pixels[0], tr = pixels[w-1], bl = pixels[(h-1)*w], br = pixels[w*h-1];
        // Inspect every pixel before replacing content: a small but legitimate logo must survive.
        for (int y=0; y<h; y++) {
            int v = y*256/(h-1), left = blend(tl,bl,v), right = blend(tr,br,v);
            for (int x=0; x<w; x++)
                if (distance(pixels[y*w+x],blend(left,right,x*256/(w-1))) > 180) return false;
        }
        for (int y=0; y<h; y++) {
            int v = y*256/(h-1), left = blend(tl,bl,v), right = blend(tr,br,v);
            for (int x=0; x<w; x++) pixels[y*w+x] = blend(left,right,x*256/(w-1));
        }
        return true;
    }

    private static int blend(int a, int b, int weight) {
        return rgb(mix(red(a),red(b),weight), mix(green(a),green(b),weight), mix(blue(a),blue(b),weight));
    }

    // On coloured plastic, an unsaturated reflection adds roughly the same light to all channels.
    // Absorb a minor reflected shade into the common printed ink when their chroma agrees.
    private static void consolidateShades(byte[] labels,int[] inks) {
        int[] counts = new int[inks.length];
        for (byte ink : labels) counts[ink]++;
        byte[] replacement = new byte[inks.length];
        for (int i=0;i<inks.length;i++) {
            replacement[i]=(byte)i;
            int best=0;
            for (int j=0;j<inks.length;j++) {
                if (counts[j] <= Math.max(best, counts[i]*2)) continue;
                int dr=red(inks[i])-red(inks[j]), dg=green(inks[i])-green(inks[j]), db=blue(inks[i])-blue(inks[j]);
                int max=Math.max(dr,Math.max(dg,db)), min=Math.min(dr,Math.min(dg,db));
                int chromaTolerance = green(inks[j]) > 120 ? 17 : 8;
                if (min < -51 || max > 58 || max-min > chromaTolerance) continue;
                best=counts[j];
                replacement[i]=(byte)j;
            }
        }
        for (int i=0;i<labels.length;i++) labels[i]=replacement[labels[i]];
    }

    /** Label connected ink shapes, then merge isolated grains into their most common adjoining ink. */
    private static void mergeSpeckles(byte[] labels, int w, int h, int[] inks) {
        boolean[] seen = new boolean[labels.length];
        int[] queue = new int[labels.length], border = new int[inks.length];
        int small = Math.max(2, Math.min(20,labels.length/24000));
        for (int start=0; start<labels.length; start++) {
            if (seen[start]) continue;
            int ink = labels[start], count = 1;
            queue[0] = start;
            seen[start] = true;
            Arrays.fill(border,0);
            for (int n=0; n<count; n++) {
                int pos = queue[n], x = pos%w;
                for (int dir=0; dir<4; dir++) {
                    if (dir == 0 && x == 0 || dir == 1 && x == w-1) continue;
                    int adj = pos + (dir == 0 ? -1 : dir == 1 ? 1 : dir == 2 ? -w : w);
                    if (adj < 0 || adj >= labels.length) continue;
                    int other = labels[adj];
                    if (other != ink) border[other]++;
                    else if (!seen[adj]) { seen[adj] = true; queue[count++] = adj; }
                }
            }
            if (count > small) continue;
            int outer = ink;
            for (int j=0; j<inks.length; j++) if (border[j] > border[outer]) outer = j;
            // A small high-contrast accent can be a dot or part of fine printed type.
            boolean fringe=false;
            for (int j=0; j<inks.length;j++) if (border[j]!=0 && j!=outer &&
                    (count<=3 || count<=8 && border[j]>=2 || between(inks[ink],inks[j],inks[outer]))) fringe=true;
            if (distance(inks[ink],inks[outer]) > 22000 && !fringe) continue;
            for (int j=0; j<count; j++) labels[queue[j]] = (byte)outer;
        }
    }

    // Estimate illumination only when a broad colored ink AND pale lettering/borders get darker
    // together across the card. A gradient alone supplies no independent exposure reference.
    private static void evenLighting(int[] pixels, int w, int h) {
        if (w < 80 || h < 50) return;
        int step = Math.max(1,Math.max(w,h)/320);
        int[] chroma = new int[32*32];
        int count = 0;
        for (int y=0;y<h;y+=step) for (int x=0;x<w;x+=step) {
            int c = pixels[y*w+x], sum = red(c)+green(c)+blue(c);
            if (sum > 55) chroma[chromaKey(c,sum)]++;
            count++;
        }
        int mode = 0;
        for (int i=1;i<chroma.length;i++) if (chroma[i]>chroma[mode]) mode=i;
        int rKey = mode >> 5, gKey = mode & 31;
        if (Math.abs(rKey-10) < 2 && Math.abs(gKey-10) < 2) return;
        int cols = 12, rows = 8, tiles = cols*rows;
        int[][] base = new int[tiles][256], pale = new int[tiles][256];
        int[] nBase = new int[tiles], nPale = new int[tiles];
        int colored = 0;
        for (int y=0; y<h; y+=step) for (int x=0; x<w; x+=step) {
            int c = pixels[y*w+x], r = red(c), g = green(c), b = blue(c), sum = r+g+b;
            if (sum < 55) continue;
            int k = chromaKey(c,sum), tile = (y*rows/h)*cols+x*cols/w;
            int brightness = (r+2*g+b)/4;
            if (Math.abs((k>>5)-rKey)<=1 && Math.abs((k&31)-gKey)<=1) {
                base[tile][brightness]++; nBase[tile]++; colored++;
            } else if (brightness>62 && Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b)) < brightness*.19) {
                pale[tile][brightness]++; nPale[tile]++;
            }
        }
        if (colored < count*.45) return;
        int perCell = Math.max(1,count/tiles);
        float[] field = new float[tiles];
        int[] distribution = new int[256];
        double sx = 0, sy = 0, xx = 0, yy = 0, xy = 0;
        int pairs = 0, known = 0;
        for (int i=0;i<tiles;i++) {
            if (nBase[i] < Math.max(3,perCell/5)) continue;
            int v = percentile(base[i], nBase[i],.5f);
            if (v < 12) continue;
            field[i]=v; distribution[v]++; known++;
            if (nPale[i] < Math.max(3,perCell/100)) continue;
            int p = percentile(pale[i],nPale[i],.75f);
            sx+=v; sy+=p; xx+=v*v; yy+=p*p; xy+=v*p; pairs++;
        }
        if (known < tiles/2 || pairs < 6) return;
        double cov = xy-sx*sy/pairs, var = xx-sx*sx/pairs, refVar = yy-sy*sy/pairs;
        // Avoid calibrating the whole print to the brightest tiles under a reflection.
        int target = percentile(distribution,known,.6f);
        if (var <= 0 || refVar <= 0 || cov <= 0 || cov*cov < .58*var*refVar
                || target < percentile(distribution,known,.12f)*1.13) return;
        // The relative change of the second ink should agree with that of the background.
        double relativeSlope = cov*sx/(var*sy);
        if (relativeSlope < .52 || relativeSlope > 1.65) return;
        float[] gain = new float[tiles];
        for (int i=0; i<tiles; i++) {
            float value = field[i];
            if (value == 0) {
                double weight = 0, sum = 0;
                for (int j=0; j<tiles; j++) if (field[j]>0) {
                    int dx=i%cols-j%cols, dy=i/cols-j/cols, d=dx*dx+dy*dy;
                    double f=1.0/(d*d);
                    sum+=f*field[j]; weight+=f;
                }
                value=(float)(sum/weight);
            }
            gain[i]=Math.max(.92f,Math.min(2f,target/value));
        }
        for (int y=0;y<h;y++) {
            float gy=Math.max(0,Math.min(rows-1,(y+.5f)*rows/h-.5f));
            int top=(int)gy*cols, bottom=Math.min(tiles-cols,top+cols);
            float fy=gy-(int)gy;
            for (int x=0;x<w;x++) {
                float gx=Math.max(0,Math.min(cols-1,(x+.5f)*cols/w-.5f));
                int left=(int)gx, right=Math.min(cols-1,left+1);
                float fx=gx-left;
                float a=gain[top+left]+fx*(gain[top+right]-gain[top+left]);
                float b=gain[bottom+left]+fx*(gain[bottom+right]-gain[bottom+left]);
                float f=a+fy*(b-a);
                int i=y*w+x, c=pixels[i];
                pixels[i]=rgb(Math.min(255,Math.round(red(c)*f)),Math.min(255,Math.round(green(c)*f)),
                        Math.min(255,Math.round(blue(c)*f)));
            }
        }
    }

    private static int chromaKey(int c,int sum) {
        return (red(c)*31/sum)<<5 | green(c)*31/sum;
    }

    private static int percentile(int[] histogram,int count,float fraction) {
        int wanted=Math.max(1,Math.round(count*fraction));
        for (int i=0;i<histogram.length;i++) if ((wanted-=histogram[i])<=0) return i;
        return histogram.length-1;
    }

    private static int[] palette(int[] histogram) {
        int[] colors = new int[COLORS];
        long[] distances = new long[BINS];
        Arrays.fill(distances, 1000000);
        int count = 0;
        // Weighted farthest-point seeding keeps small contrasting logos and avoids spending every ink on a shadow.
        for (; count < COLORS; count++) {
            long best = 0;
            int key = 0;
            for (int k = 0; k < BINS; k++) {
                if (histogram[k] == 0) continue;
                if (count > 0) distances[k] = Math.min(distances[k], distance(representative(k), colors[count - 1]));
                if (distances[k] < 2000) continue;
                long score = distances[k] * (long)(1 + Math.sqrt(histogram[k]));
                if (score > best) { best = score; key = k; }
            }
            if (best == 0) break;
            colors[count] = representative(key);
        }
        return Arrays.copyOf(colors, count);
    }

    private static int nearest(int c, int[] colors) {
        int best = Integer.MAX_VALUE, result = 0;
        for (int i=0; i<colors.length; i++) {
            int diff = distance(c, colors[i]);
            if (diff < best) { best = diff; result = i; }
        }
        return result;
    }

    private static int distance(int a, int b) {
        int r = red(a) - red(b), g = green(a) - green(b), d = blue(a) - blue(b);
        return 2*r*r + 3*g*g + d*d;
    }
    private static int red(int c) { return c >> 16 & 255; }
    private static int green(int c) { return c >> 8 & 255; }
    private static int blue(int c) { return c & 255; }
    private static int rgb(int r, int g, int b) { return 0xff000000 | r << 16 | g << 8 | b; }
    private static int mix(int a, int b, int weight) { return (a * (256 - weight) + b * weight) >> 8; }
    private static int bin(int c) { return (red(c) >> 3) << 10 | (green(c) >> 3) << 5 | (blue(c) >> 3); }
    private static int representative(int k) { return rgb(((k >> 10) << 3) + 4, ((k >> 5 & 31) << 3) + 4, ((k & 31) << 3) + 4); }
    private FlatArtwork() {}
}
