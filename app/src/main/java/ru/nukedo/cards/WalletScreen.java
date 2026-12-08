package ru.nukedo.cards;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;

abstract class WalletScreen extends Activity {
    static final int BASE = 0xff282623, TEXT = 0xfff7efdf, MUTED = 0xffc9c0b2;
    static final int SURFACE = 0xff37332f, CREAM = 0xfff3e9d6, INK = 0xff25221f;
    static final int FULL = -1, WRAP = -2;
    LinearLayout page;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        FrameLayout safe = new FrameLayout(this);
        safe.setBackgroundColor(BASE);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        safe.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                onKeyboardInsets(insets.isVisible(WindowInsets.Type.ime()), view.getHeight()-edges.top-edges.bottom);
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            } else {
                onKeyboardInsets(insets.getSystemWindowInsetBottom() > insets.getStableInsetBottom()+dp(60),
                        view.getHeight()-insets.getSystemWindowInsetTop()-insets.getSystemWindowInsetBottom());
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        page = column();
        page.setFocusableInTouchMode(true);
        safe.addView(page, new FrameLayout.LayoutParams(FULL, FULL, Gravity.CENTER_HORIZONTAL));
        safe.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int width = Math.min(dp(620), r - l - safe.getPaddingLeft() - safe.getPaddingRight());
            if (width > 0 && page.getLayoutParams().width != width) {
                android.view.ViewGroup.LayoutParams p = page.getLayoutParams();
                p.width = width;
                page.setLayoutParams(p);
            }
        });
        setContentView(safe);
    }

    int dp(float v) { return Math.round(getResources().getDisplayMetrics().density * v); }
    boolean shortScreen() { return getResources().getConfiguration().screenHeightDp < 540; }
    int widthDp() { return Math.min(620, getResources().getConfiguration().screenWidthDp); }

    void onKeyboardInsets(boolean visible, int availablePixels) {}

    void reset() {
        page.removeAllViews();
        page.setPadding(dp(16), dp(shortScreen() ? 4 : 10), dp(16), dp(shortScreen() ? 6 : 14));
    }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }
    LinearLayout.LayoutParams weighted() { return new LinearLayout.LayoutParams(FULL, 0, 1); }
    GradientDrawable rounded(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(radius));
        bg.setColor(color);
        return bg;
    }
    TextView label(String value, float size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        text.setIncludeFontPadding(false);
        return text;
    }
    void gap(LinearLayout parent, int size) { parent.addView(new View(this), 1, dp(size)); }
    Button action(String caption, boolean primary, Runnable click) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(caption);
        b.setTextSize(17);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(primary ? INK : TEXT);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setBackgroundTintList(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33898679),
                rounded(primary ? CREAM : SURFACE, 16), null));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(50));
        b.setMinimumHeight(dp(50));
        b.setOnClickListener(v -> click.run());
        return b;
    }
    ImageButton icon(int resource, String description, Runnable click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(resource);
        b.setColorFilter(TEXT);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x447d756a), null,
                rounded(Color.WHITE, 24)));
        b.setContentDescription(description);
        b.setOnClickListener(v -> click.run());
        return b;
    }
    void heading(String title, Runnable back, Runnable settings) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        if (back != null) line.addView(icon(R.drawable.ic_back, "Назад", back), dp(48), dp(48));
        TextView name = label(title, back == null ? 34 : 24, TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setGravity(back == null ? Gravity.START : Gravity.CENTER);
        line.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (settings != null)
            line.addView(icon(R.drawable.ic_settings, "Настройки", settings), dp(48), dp(48));
        else if (back != null) line.addView(new View(this), dp(48), 1);
        page.addView(line, FULL, WRAP);
        gap(page, shortScreen() ? 6 : 14);
    }
    LinearLayout scrolling(boolean center) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = column();
        if (center) body.setGravity(Gravity.CENTER);
        scroll.addView(body, FULL, WRAP);
        page.addView(scroll, weighted());
        return body;
    }
    void notice(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    static int art(String style) {
        if ("book".equals(style)) return R.drawable.cover_book;
        if ("coffee".equals(style)) return R.drawable.cover_coffee;
        return R.drawable.cover_leaf;
    }
    void cashierLight(boolean enabled) {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = enabled ? 1f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(p);
        if (enabled) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
