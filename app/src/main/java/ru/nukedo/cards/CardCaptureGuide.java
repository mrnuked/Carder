package ru.nukedo.cards;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Transparent rounded card opening over the live preview, with the instruction directly above it. */
final class CardCaptureGuide extends FrameLayout {
    private final WalletScreen screen;
    private final TextView hint;
    private final RectF card = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shade = new Path();
    private float focusX = -1, focusY;
    private int focusColor;
    private final Runnable hideMark = this::clearFocusMark;
    private String currentMessage;

    CardCaptureGuide(WalletScreen screen, String message) {
        super(screen);
        this.screen = screen;
        setWillNotDraw(false);
        hint = screen.label(message, 16, 0xffffffff, true);
        hint.setGravity(Gravity.CENTER);
        hint.setMaxLines(3);
        hint.setShadowLayer(screen.dp(3), 0, screen.dp(1), 0xff161311);
        hint.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(hint);
    }

    void message(String text) {
        currentMessage = text;
        hint.setText(text);
    }

    void markFocus(float x, float y) {
        focusX = x;
        focusY = y;
        focusColor = 0xfff3e9d6;
        if (currentMessage != null) hint.setText(currentMessage);
        removeCallbacks(hideMark);
        postDelayed(hideMark, 2500);
        invalidate();
    }

    void focusResult(boolean sharp) {
        if (focusX < 0) return;
        focusColor = sharp ? 0xff9aebad : 0xffffba67;
        if (!sharp) hint.setText("Отодвиньте телефон и коснитесь карты ещё раз");
        removeCallbacks(hideMark);
        postDelayed(hideMark, sharp ? 1050 : 2400);
        invalidate();
    }

    void clearFocusMark() {
        removeCallbacks(hideMark);
        focusX = -1;
        if (currentMessage != null) hint.setText(currentMessage);
        invalidate();
    }

    float[] opening() { return new float[]{card.left,card.top,card.right,card.bottom}; }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        setMeasuredDimension(w,h);
        int side = screen.dp(14);
        hint.measure(MeasureSpec.makeMeasureSpec(Math.max(1,w-2*side), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(1,h/3), MeasureSpec.AT_MOST));
        float minTop = hint.getMeasuredHeight() + screen.dp(20);
        float controls = screen.dp(h < screen.dp(390) ? 70 : 96);
        float room = Math.max(1,h-controls-minTop);
        float ratio = 85.60f / 53.98f;
        float cardW = Math.min(Math.max(1,w-2*side), room*ratio);
        float cardH = cardW/ratio;
        float top = minTop + (room-cardH)*.42f;
        card.set((w-cardW)/2f,top,(w+cardW)/2f,top+cardH);
        float radius = Math.min(screen.dp(14),cardH*.065f);
        shade.reset();
        shade.setFillType(Path.FillType.EVEN_ODD);
        shade.addRect(0,0,w,h,Path.Direction.CW);
        shade.addRoundRect(card,radius,radius,Path.Direction.CW);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int x = (getWidth()-hint.getMeasuredWidth())/2;
        int bottom = Math.round(card.top)-screen.dp(10);
        hint.layout(x,bottom-hint.getMeasuredHeight(),x+hint.getMeasuredWidth(),bottom);
    }

    @Override protected void onDraw(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xa32a2725);
        canvas.drawPath(shade,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(screen.dp(1));
        paint.setColor(0xdaf8eddb);
        float radius = Math.min(screen.dp(14),card.height()*.065f);
        canvas.drawRoundRect(card,radius,radius,paint);
        if (focusX >= 0) {
            float r = screen.dp(22);
            paint.setStrokeWidth(screen.dp(2));
            paint.setColor(focusColor);
            canvas.drawCircle(focusX,focusY,r,paint);
        }
    }
}
