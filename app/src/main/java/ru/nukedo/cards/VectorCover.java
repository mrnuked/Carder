package ru.nukedo.cards;

import android.graphics.Bitmap;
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
import android.widget.ImageView;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Immutable drawing shared between tiles and checkout. Each view owns its drawable bounds. */
final class VectorCover {
    private final int width, height, background;
    private final List<Ink> inks = new ArrayList<>();
    private final int[] gradient;
    private final LinearGradient top, bottom, fade;
    private int size=512;

    VectorCover(int[] pixels,int[] source,int width,int height,int baseColor) {
        this(width,height,baseColor==0 ? pixels[0] : baseColor,baseColor==0 ?
                new int[]{pixels[width-1],pixels[pixels.length-width],pixels[pixels.length-1]} : null);
        if (baseColor==0) return;
        ContourFit fitter=new ContourFit(source,pixels,width,height);
        InkContours.draw(pixels,width,height,baseColor,new InkContours.Painter() {
            private int ink;
            private VectorPath path;
            private boolean shared;
            public void begin(int color) {
                ink=color;
                path=new VectorPath();
                shared=false;
            }
            public void sharedEdge() { shared=true; }
            public void loop(int[] vertices,int count,int stride) {
                fitter.trace(path,vertices,count,stride);
            }
            public void fill() {
                if (path.size()>0) addInk(ink,path,shared);
            }
        });
    }

    private VectorCover(int w,int h,int base,int[] corners) {
        width=w;
        height=h;
        background=base;
        gradient=corners;
        if (gradient!=null) {
            top=horizontal(background,gradient[0]);
            bottom=horizontal(gradient[1],gradient[2]);
            fade=new LinearGradient(0,0,0,height,0,0xff000000,Shader.TileMode.CLAMP);
        } else {
            top=bottom=fade=null;
        }
    }

    private LinearGradient horizontal(int left, int right) {
        return new LinearGradient(0,0,width,0,left,right,Shader.TileMode.CLAMP);
    }

    private static final class Ink {
        final int color;
        final Path shape;
        final VectorPath commands;
        final boolean shared;
        Ink(int color,VectorPath path,boolean shared) {
            this.color=color;
            this.shared=shared;
            commands=path;
            shape=path.build();
        }
    }

    private void addInk(int color,VectorPath path,boolean shared) {
        inks.add(new Ink(color,path,shared));
        size+=256+path.size()*16;
    }

    int cacheBytes() { return size; }

    void writeTo(DataOutput out) throws IOException {
        out.writeInt(width); out.writeInt(height); out.writeInt(background);
        out.writeBoolean(gradient!=null);
        if (gradient!=null) for (int c:gradient) out.writeInt(c);
        out.writeInt(inks.size());
        for (Ink ink:inks) {
            out.writeInt(ink.color);
            out.writeBoolean(ink.shared);
            ink.commands.writeTo(out);
        }
    }

    static VectorCover readFrom(DataInput in) throws IOException {
        int w=in.readInt(), h=in.readInt(), base=in.readInt();
        if (w<1 || h<1 || w>1600 || h>1600) throw new IOException("Invalid dimensions");
        int[] gradient=in.readBoolean() ? new int[]{in.readInt(),in.readInt(),in.readInt()} : null;
        int layers=in.readInt();
        if (layers<0 || layers>16 || gradient!=null && layers>0) throw new IOException("Invalid ink count");
        VectorCover cover=new VectorCover(w,h,base,gradient);
        int budget=800000;
        for (int i=0;i<layers;i++) {
            int color=in.readInt();
            boolean shared=in.readBoolean();
            VectorPath path=VectorPath.readFrom(in,budget);
            budget-=path.size();
            cover.addInk(color,path,shared);
        }
        return cover;
    }

    Drawable drawable() {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            private final PorterDuffXfermode mask = new PorterDuffXfermode(PorterDuff.Mode.DST_IN);
            private Bitmap preview;
            @Override public int getIntrinsicWidth() { return width; }
            @Override public int getIntrinsicHeight() { return height; }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
            @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }

            @Override public void draw(Canvas canvas) {
                Rect bounds=getBounds();
                if (bounds.isEmpty()) return;
                int w=bounds.width(), h=bounds.height();
                // ImageView keeps the intrinsic bounds when it applies CENTER_CROP or FIT_CENTER.
                if (getCallback() instanceof ImageView view && view.getWidth()>0 && view.getHeight()>0) {
                    float sx=(float)view.getWidth()/w, sy=(float)view.getHeight()/h;
                    float scale=view.getScaleType()==ImageView.ScaleType.CENTER_CROP ?
                            Math.max(sx,sy) : Math.min(sx,sy);
                    w=Math.max(1,Math.round(w*scale)); h=Math.max(1,Math.round(h*scale));
                }
                // Bound the temporary surface. At large sizes draw the paths at native resolution.
                if (top==null && (long)w*h<=400000 && Math.max(w,h)<=1024 && paint.getAlpha()==255
                        && paint.getColorFilter()==null) {
                    if (preview==null || preview.getWidth()!=w || preview.getHeight()!=h) {
                        Bitmap high=Bitmap.createBitmap(2*w,2*h,Bitmap.Config.ARGB_8888);
                        render(new Canvas(high),2*w,2*h);
                        preview=Bitmap.createScaledBitmap(high,w,h,true);
                        high.recycle();
                    }
                    canvas.drawBitmap(preview,null,bounds,paint);
                } else {
                    preview=null;
                    int saved=canvas.save();
                    canvas.translate(bounds.left,bounds.top);
                    render(canvas,bounds.width(),bounds.height());
                    canvas.restoreToCount(saved);
                }
            }

            private void render(Canvas canvas,int w,int h) {
                int saved=canvas.save();
                canvas.scale((float)w/width,(float)h/height);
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
                    canvas.restoreToCount(layer);
                } else {
                    paint.setStrokeJoin(Paint.Join.ROUND);
                    for (Ink ink : inks) {
                        // The two fitted sides of a shared edge may differ slightly.
                        // Allow more overlap on adjoining fills than on isolated lettering.
                        paint.setStrokeWidth(ink.shared ? 1.65f : .45f);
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
