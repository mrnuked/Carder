package ru.nukedo.cards;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.List;

/** Immutable drawing shared between tiles and checkout. Each view owns its drawable bounds. */
final class VectorCover {
    private final int width, height, background;
    private final List<Ink> inks = new ArrayList<>();
    private final LinearGradient top, bottom, fade;
    private int points;

    VectorCover(int[] pixels, int width, int height, int baseColor) {
        this.width = width;
        this.height = height;
        if (baseColor == 0) {
            background = pixels[0];
            top = horizontal(pixels[0], pixels[width-1]);
            bottom = horizontal(pixels[pixels.length-width], pixels[pixels.length-1]);
            fade = new LinearGradient(0,0,0,height,0,0xff000000,Shader.TileMode.CLAMP);
        } else {
            top = bottom = fade = null;
            background = baseColor;
            InkContours.draw(pixels, width, height, background, new InkContours.Painter() {
                private Ink layer;
                public void begin(int color) {
                    layer = new Ink(color);
                }
                public void loop(int[] vertices, int count, int stride) {
                    if (count < 3) return;
                    addContour(layer.shape, vertices, count, stride);
                    points += count;
                }
                public void fill() {
                    if (!layer.shape.isEmpty()) inks.add(layer);
                }
            });
        }
    }

    private LinearGradient horizontal(int left, int right) {
        return new LinearGradient(0,0,width,0,left,right,Shader.TileMode.CLAMP);
    }

    private static final class Ink {
        final int color;
        final Path shape = new Path();
        Ink(int color) {
            this.color = color;
            shape.setFillType(Path.FillType.EVEN_ODD);
        }
    }

    // Round the small steps of a traced curve. Keep sharp corners and the ends of straight strokes.
    private static void addContour(Path path, int[] vertices, int count, int stride) {
        if (count >= 12 && drawOval(path, vertices, count, stride)) return;
        int last = vertices[count-1], first = vertices[0];
        path.moveTo((last%stride+first%stride)*.5f, (last/stride+first/stride)*.5f);
        for (int i=0; i<count; i++) {
            int current = vertices[i], next = vertices[(i+1)%count];
            int x = current%stride, y = current/stride;
            int dx = x-last%stride, dy = y-last/stride;
            int nx = next%stride-x, ny = next/stride-y;
            float midX = x+nx*.5f, midY = y+ny*.5f;
            if (dx*nx + dy*ny > 0 || (dx*dx+dy*dy <= 2 && nx*nx+ny*ny <= 2)) {
                // Limit the rounding radius on long edges such as angled logotypes.
                float fraction = Math.min(.5f, 2f/Math.max(Math.abs(dx),Math.abs(dy)));
                path.lineTo(x-dx*fraction,y-dy*fraction);
                fraction = Math.min(.5f, 2f/Math.max(Math.abs(nx),Math.abs(ny)));
                path.quadTo(x,y,x+nx*fraction,y+ny*fraction);
            } else {
                path.lineTo(x,y);
            }
            path.lineTo(midX,midY);
            last = current;
        }
        path.close();
    }

    // Fit closed circular marks as curves only when the whole perimeter follows the ellipse.
    private static boolean drawOval(Path path, int[] vertices, int count, int stride) {
        int left=stride, right=0, top=Integer.MAX_VALUE, bottom=0;
        double twiceArea=0;
        for (int i=0; i<count; i++) {
            int x=vertices[i]%stride, y=vertices[i]/stride;
            left=Math.min(left,x); right=Math.max(right,x);
            top=Math.min(top,y); bottom=Math.max(bottom,y);
            int next=vertices[(i+1)%count];
            twiceArea+=x*(next/stride)-y*(next%stride);
        }
        float rx=(right-left)*.5f, ry=(bottom-top)*.5f;
        if (rx<5 || ry<5 || Math.abs(Math.abs(twiceArea)/(2*Math.PI*rx*ry)-1)>.055) return false;
        double tolerance = Math.min(.13,1.6/Math.min(rx,ry));
        for (int i=0; i<count; i++) {
            float x=(vertices[i]%stride-left-rx)/rx, y=(vertices[i]/stride-top-ry)/ry;
            if (Math.abs(Math.sqrt(x*x+y*y)-1)>tolerance) return false;
        }
        // A counter in a letter winds opposite to its outline. Preserve this even on
        // renderers that use non-zero winding for stroked paths.
        path.addOval(left,top,right,bottom,twiceArea>0 ? Path.Direction.CW : Path.Direction.CCW);
        return true;
    }

    int cacheBytes() { return 512 + inks.size()*256 + points*48; }

    Drawable drawable() {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final PorterDuffXfermode mask = new PorterDuffXfermode(PorterDuff.Mode.DST_IN);
            @Override public int getIntrinsicWidth() { return width; }
            @Override public int getIntrinsicHeight() { return height; }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
            @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }

            @Override public void draw(Canvas canvas) {
                Rect bounds = getBounds();
                if (bounds.isEmpty()) return;
                int saved = canvas.save();
                canvas.translate(bounds.left,bounds.top);
                canvas.scale((float)bounds.width()/width,(float)bounds.height()/height);
                canvas.clipRect(0,0,width,height);
                int alpha = paint.getAlpha();
                paint.setColor(background);
                paint.setAlpha(alpha);
                paint.setShader(top);
                canvas.drawRect(0,0,width,height,paint);
                if (bottom != null) {
                    int layer = canvas.saveLayer(0,0,width,height,null);
                    paint.setShader(bottom);
                    canvas.drawRect(0,0,width,height,paint);
                    paint.setShader(fade);
                    paint.setXfermode(mask);
                    canvas.drawRect(0,0,width,height,paint);
                    paint.setXfermode(null);
                    paint.setShader(null);
                    canvas.restoreToCount(layer);
                } else {
                    // A small overlap prevents hairline seams between two adjacent coloured shapes.
                    paint.setStrokeWidth(.45f);
                    paint.setStrokeJoin(Paint.Join.ROUND);
                    for (Ink ink : inks) {
                        paint.setColor(ink.color);
                        paint.setAlpha(alpha);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawPath(ink.shape,paint);
                        paint.setStyle(Paint.Style.STROKE);
                        canvas.drawPath(ink.shape,paint);
                    }
                    paint.setStyle(Paint.Style.FILL);
                }
                canvas.restoreToCount(saved);
            }
        };
    }
}
