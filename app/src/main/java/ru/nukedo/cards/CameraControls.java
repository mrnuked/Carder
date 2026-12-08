package ru.nukedo.cards;

import android.app.AlertDialog;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;

/** Optional controls below the live view. A single tap or pinch works with the panel closed. */
final class CameraControls extends LinearLayout {
    interface LensSelection { void select(String key); }

    final TextView toggle;
    private final WalletScreen screen;
    private final StillCameraPreview preview;
    private final CardCaptureGuide guide;
    private final LensSelection select;
    private final TextView lensesButton, zoomButton, focusButton, startLabel, endLabel;
    private final LinearLayout adjustment;
    private final SeekBar slider;
    private final NumberFormat zoomFormat = NumberFormat.getNumberInstance();
    private final ScaleGestureDetector pinch;
    private CameraLens lens;
    private List<CameraLens> choices = Collections.emptyList();
    private boolean expanded, focusing, moved;
    private float zoom, focus, downX, downY;
    private float tapX = -1, tapY;
    private final int slop;

    CameraControls(WalletScreen screen, StillCameraPreview preview, CardCaptureGuide guide, LensSelection select) {
        super(screen);
        this.screen = screen;
        this.preview = preview;
        this.guide = guide;
        this.select = select;
        slop = ViewConfiguration.get(screen).getScaledTouchSlop();
        zoomFormat.setMaximumFractionDigits(1);
        setOrientation(VERTICAL);
        setPadding(screen.dp(8),0,screen.dp(8),0);
        toggle = button("Камера ▾", () -> {
            expanded = !expanded;
            refresh();
        });
        toggle.setVisibility(GONE);
        setVisibility(GONE);
        LinearLayout row = new LinearLayout(screen);
        addView(row, -1, -2);
        lensesButton = button("Объектив", this::chooseLens);
        zoomButton = button("Зум", () -> { focusing = false; refresh(); });
        focusButton = button("Фокус", () -> { focusing = true; refresh(); });
        for (TextView tab : new TextView[]{lensesButton,zoomButton,focusButton})
            row.addView(tab, new LayoutParams(0,-2,1));

        adjustment = new LinearLayout(screen);
        adjustment.setGravity(Gravity.CENTER_VERTICAL);
        addView(adjustment,-1,-2);
        startLabel = screen.label("",14,WalletScreen.MUTED,false);
        endLabel = screen.label("",14,WalletScreen.MUTED,false);
        adjustment.addView(startLabel,-2,-2);
        slider = new SeekBar(screen);
        slider.setMax(101);
        adjustment.addView(slider, new LayoutParams(0,screen.dp(44),1));
        adjustment.addView(endLabel,-2,-2);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar,int progress,boolean user) {
                if (!user || lens == null) return;
                if (focusing) {
                    // First stop restores AF. The rest move continuously from far to near.
                    focus = progress == 0 ? -1 : (progress-1) * lens.maxFocus / 100f;
                    preview.focus(focus);
                    guide.clearFocusMark();
                } else {
                    zoom = (float)(lens.minZoom * Math.pow(lens.maxZoom/lens.minZoom, progress/101.0));
                    preview.zoom(zoom);
                }
                captions();
            }
        });
        pinch = new ScaleGestureDetector(screen,new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                if (lens == null || !canZoom()) return false;
                zoom = Math.max(lens.minZoom,Math.min(lens.maxZoom,zoom*detector.getScaleFactor()));
                preview.zoom(zoom);
                refresh();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        guide.setOnClickListener(v -> {
            if (tapX >= 0) focusAt(tapX,tapY);
            else focusAt(guide.getWidth()/2f,guide.getHeight()/2f);
        });
        guide.setOnTouchListener((v,e) -> touch(v,e));
    }

    void bind(CameraLens current,List<CameraLens> lenses,float zoom,float focus) {
        this.lens = current;
        this.choices = lenses;
        this.zoom = zoom;
        this.focus = focus;
        if (lens.maxFocus <= 0) focusing = false;
        else if (!canZoom()) focusing = true;
        interactive(true);
        guide.setClickable(lens.tapFocus);
        guide.setContentDescription(lens.tapFocus ? "Предпросмотр. Нажмите, чтобы сфокусироваться" : "Предпросмотр камеры");
        refresh();
    }

    void hold() {
        lens = null;
        choices = Collections.emptyList();
        guide.clearFocusMark();
        interactive(false);
    }

    void suspend() {
        hold();
        toggle.setVisibility(GONE);
        setVisibility(GONE);
    }

    private void interactive(boolean active) {
        toggle.setEnabled(active);
        lensesButton.setEnabled(active);
        zoomButton.setEnabled(active);
        focusButton.setEnabled(active);
        slider.setEnabled(active);
    }

    private TextView button(String title,Runnable clicked) {
        TextView view = screen.label(title,15,WalletScreen.TEXT,true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(screen.dp(6),screen.dp(3),screen.dp(6),screen.dp(3));
        view.setMinHeight(screen.dp(44));
        view.setFocusable(true);
        view.setOnClickListener(v -> clicked.run());
        return view;
    }

    private boolean canZoom() { return lens.maxZoom > lens.minZoom; }
    private String ratio(float value) { return zoomFormat.format(value)+"×"; }
    private void captions() {
        zoomButton.setText("Зум " + ratio(zoom));
        focusButton.setText(focus < 0 ? "Фокус: авто" : "Фокус: ручн.");
        toggle.setText(zoom > 1.05f || zoom < .95f ? "Камера " + ratio(zoom) + (expanded ? " ▴" : " ▾")
                : expanded ? "Камера ▴" : "Камера ▾");
    }

    private void refresh() {
        if (lens == null) return;
        boolean hasZoom = canZoom(), hasFocus = lens.maxFocus > 0;
        boolean hasControls = choices.size()>1 || hasZoom || hasFocus;
        toggle.setVisibility(hasControls ? VISIBLE : GONE);
        toggle.setContentDescription(expanded ? "Закрыть настройки камеры" : "Настройки камеры");
        setVisibility(hasControls && expanded ? VISIBLE : GONE);
        lensesButton.setVisibility(choices.size()>1 ? VISIBLE : GONE);
        lensesButton.setContentDescription("Выбрать объектив. " + lens.label);
        zoomButton.setVisibility(hasZoom ? VISIBLE : GONE);
        focusButton.setVisibility(hasFocus ? VISIBLE : GONE);
        zoomButton.setBackgroundColor(!focusing ? WalletScreen.SURFACE : Color.TRANSPARENT);
        focusButton.setBackgroundColor(focusing ? WalletScreen.SURFACE : Color.TRANSPARENT);
        adjustment.setVisibility(hasZoom || hasFocus ? VISIBLE : GONE);
        startLabel.setText(focusing ? "Авто" : ratio(lens.minZoom));
        endLabel.setText(focusing ? "Ближе" : ratio(lens.maxZoom));
        slider.setContentDescription(focusing ? "Дистанция фокусировки. В крайнем левом положении автофокус"
                : lens.softwareZoom ? "Цифровой зум" : "Масштаб камеры");
        if (focusing && hasFocus)
            slider.setProgress(focus < 0 ? 0 : 1+Math.round(100*focus/lens.maxFocus));
        else if (hasZoom)
            slider.setProgress((int)Math.round(101*Math.log(zoom/lens.minZoom)/Math.log(lens.maxZoom/lens.minZoom)));
        captions();
    }

    private void chooseLens() {
        if (lens == null) return;
        List<CameraLens> list = choices;
        String[] labels = new String[list.size()];
        int selected = -1;
        for (int i=0;i<list.size();i++) {
            labels[i] = list.get(i).label;
            if (list.get(i).key.equals(lens.key)) selected = i;
        }
        new AlertDialog.Builder(screen).setTitle("Объектив").setSingleChoiceItems(labels,selected,(dialog,i) -> {
            dialog.dismiss();
            if (lens != null && !lens.key.equals(list.get(i).key)) select.select(list.get(i).key);
        }).setNegativeButton("Отмена",null).show();
    }

    private boolean touch(View view, MotionEvent e) {
        if (lens == null) return false;
        pinch.onTouchEvent(e);
        float x=e.getX(), y=e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                moved = false;
                downX = x;
                downY = y;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                moved = true;
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(x-downX)>slop || Math.abs(y-downY)>slop) moved = true;
                break;
            case MotionEvent.ACTION_UP:
                if (!moved && lens.tapFocus) {
                    tapX = x;
                    tapY = y;
                    view.performClick();
                    tapX = -1;
                }
                break;
        }
        return true;
    }

    private void focusAt(float x,float y) {
        if (lens == null || !lens.tapFocus || guide.getWidth()==0 || guide.getHeight()==0) return;
        if (focus >= 0) {
            focus = -1;
            preview.focus(-1);
            refresh();
        }
        guide.markFocus(x,y);
        preview.focusAt(x/guide.getWidth(),y/guide.getHeight());
    }
}
