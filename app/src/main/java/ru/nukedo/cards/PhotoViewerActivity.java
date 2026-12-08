package ru.nukedo.cards;

import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;
import java.io.File;

public final class PhotoViewerActivity extends WalletScreen {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String ref = getIntent().getStringExtra("photo");
        File file = ref == null ? null : CardPhotos.file(this, ref);
        if (file == null || !file.isFile()) { notice("Снимок недоступен"); finish(); return; }
        reset();
        boolean front = getIntent().getBooleanExtra("front", false);
        heading(front ? "Лицевая сторона" : "Оборот карты", this::finish, null);
        ZoomImage photo = new ZoomImage();
        photo.setContentDescription(front ? "Фотография лицевой стороны" : "Фотография оборота");
        page.addView(photo, weighted());
        PhotoImages.show(photo,file,1800);
    }
    private final class ZoomImage extends ImageView {
        private final Matrix transform = new Matrix();
        private final RectF bounds = new RectF();
        private final ScaleGestureDetector pinch;
        private final GestureDetector gesture;
        private float zoom=1, shiftX, shiftY;
        ZoomImage() {
            super(PhotoViewerActivity.this);
            setScaleType(ScaleType.MATRIX);
            pinch = new ScaleGestureDetector(getContext(),new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    zoomTo(zoom*d.getScaleFactor(),d.getFocusX(),d.getFocusY()); return true;
                }
            });
            gesture = new GestureDetector(getContext(),new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    zoomTo(zoom > 1.1f ? 1 : 2.5f,e.getX(),e.getY()); return true;
                }
                @Override public boolean onScroll(MotionEvent down, MotionEvent move,float dx,float dy) {
                    if (!pinch.isInProgress()) { shiftX-=dx; shiftY-=dy; update(); }
                    return true;
                }
            });
        }
        @Override public void setImageDrawable(Drawable d) { super.setImageDrawable(d); update(); }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) { super.onSizeChanged(w,h,oldW,oldH); update(); }
        private void zoomTo(float next,float x,float y) {
            float scale = Math.max(1,Math.min(6,next));
            float factor = scale/zoom;
            shiftX = (shiftX + getWidth()/2f - x)*factor - getWidth()/2f + x;
            shiftY = (shiftY + getHeight()/2f - y)*factor - getHeight()/2f + y;
            zoom = scale;
            update();
        }
        private void update() {
            Drawable d = getDrawable();
            if (transform == null || d == null || getWidth()==0 || getHeight()==0) return;
            bounds.set(0,0,d.getIntrinsicWidth(),d.getIntrinsicHeight());
            float scale = Math.min(getWidth()/bounds.width(),getHeight()/bounds.height())*zoom;
            float dx = (getWidth()-scale*bounds.width())/2f, dy=(getHeight()-scale*bounds.height())/2f;
            float maxX=Math.max(0,-dx), maxY=Math.max(0,-dy);
            shiftX=Math.min(maxX,Math.max(-maxX,shiftX));
            shiftY=Math.min(maxY,Math.max(-maxY,shiftY));
            transform.setScale(scale,scale);
            transform.postTranslate(dx+shiftX,dy+shiftY);
            setImageMatrix(transform);
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            pinch.onTouchEvent(event);
            gesture.onTouchEvent(event);
            return true;
        }
    }
}
