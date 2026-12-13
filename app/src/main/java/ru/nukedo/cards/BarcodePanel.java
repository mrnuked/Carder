package ru.nukedo.cards;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** Re-encode at the actual available pixel size so module edges stay sharp. */
final class BarcodePanel extends View {
    private final String format, value;
    private Bitmap code;
    private final Paint paint = new Paint();

    BarcodePanel(Context context, String format, String value) {
        super(context);
        this.format = format;
        this.value = value;
        setContentDescription(switch (format) {
            case "QR_CODE" -> "QR-код";
            case "DATA_MATRIX" -> "Код Data Matrix";
            case "AZTEC" -> "Код Aztec";
            case "PDF_417" -> "Код PDF417";
            default -> "Штрихкод";
        });
        setBackgroundColor(Color.WHITE);
    }
    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        code = null;
        if (w > 0 && h > 0) {
            try { code = BarcodeImages.render(format, value, w, h); }
            catch (IllegalArgumentException ignored) { /* Rotation can give a dense code more room. */ }
        }
    }
    @Override protected void onDraw(Canvas canvas) {
        if (code != null && code.getWidth() <= getWidth() && code.getHeight() <= getHeight()) {
            canvas.drawBitmap(code, (getWidth()-code.getWidth())/2, (getHeight()-code.getHeight())/2, null);
        } else {
            paint.setColor(Color.DKGRAY);
            paint.setAntiAlias(true);
            paint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Поверните экран для показа кода", getWidth()/2f, getHeight()/2f, paint);
        }
    }
}
