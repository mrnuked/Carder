package ru.nukedo.cards;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Recycled rows keep the full collection scrollable even when it contains hundreds of photos. */
final class CardCollection extends BaseAdapter {
    private final WalletScreen screen;
    private final List<Card> all, frequent;
    private final Consumer<Card> open, remove;
    private final SharedPreferences usage;
    private final int columns;

    CardCollection(WalletScreen screen, List<Card> cards, Consumer<Card> open, Consumer<Card> remove) {
        this.screen = screen;
        this.all = cards;
        this.open = open;
        this.remove = remove;
        columns = screen.widthDp() < 245 ? 1 : 2;
        usage = screen.getSharedPreferences("card-usage", 0);
        ArrayList<Card> ranked = new ArrayList<>();
        Map<Card,Integer> counts = new HashMap<>();
        for (Card card : cards) {
            int visits = usage.getInt(TransferCodec.digest(card.key()), 0);
            if (visits >= 2) {
                ranked.add(card);
                counts.put(card, visits);
            }
        }
        Collections.sort(ranked, (a, b) -> Integer.compare(counts.get(b), counts.get(a)));
        frequent = ranked.subList(0, Math.min(6, ranked.size()));
    }

    private int frequentRows() { return frequent.isEmpty() ? 0 : 1 + rowCount(frequent.size(), columns + 1); }
    private static int rowCount(int size, int cols) { return (size + cols - 1) / cols; }
    @Override public int getCount() { return frequentRows() + 1 + rowCount(all.size(), columns); }
    @Override public Object getItem(int position) { return position; }
    @Override public long getItemId(int position) { return position; }
    @Override public int getViewTypeCount() { return 3; }
    @Override public int getItemViewType(int position) {
        int split = frequentRows();
        return position == 0 || position == split ? 0 : position < split ? 1 : 2;
    }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return getItemViewType(position) != 0; }

    @Override public View getView(int position, View recycled, ViewGroup parent) {
        int type = getItemViewType(position);
        if (type == 0) {
            TextView title = recycled == null ? screen.label("", 20, WalletScreen.TEXT, true) : (TextView)recycled;
            boolean secondSection = !frequent.isEmpty() && position == frequentRows();
            title.setPadding(0, screen.dp(secondSection ? 12 : 1), 0, screen.dp(2));
            title.setText(position < frequentRows() ? "Часто используете" : "Все карты");
            return title;
        }
        boolean small = type == 1;
        int n = small ? columns + 1 : columns;
        int start = (position - 1 - (small ? 0 : frequentRows())) * n;
        List<Card> cards = small ? frequent : all;
        LinearLayout row = (LinearLayout)recycled;
        if (row == null) {
            row = new LinearLayout(screen);
            row.setBaselineAligned(false);
            for (int i = 0; i < n; i++) {
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
                if (i > 0) slot.setMarginStart(screen.dp(8));
                row.addView(new Tile(small), slot);
            }
        }
        for (int i = 0; i < n; i++) {
            Tile tile = (Tile)row.getChildAt(i);
            tile.bind(start+i < cards.size() ? cards.get(start+i) : null);
        }
        return row;
    }

    private final class Tile extends FrameLayout {
        final ImageView artwork;
        final TextView label;

        Tile(boolean small) {
            super(screen);
            setBackground(screen.rounded(WalletScreen.SURFACE, small ? 10 : 14));
            setClipToOutline(true);
            artwork = new ImageView(screen);
            artwork.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(artwork, -1, -1);
            label = screen.label("", small ? 16 : 20, WalletScreen.TEXT, true);
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setPadding(screen.dp(10), 0, screen.dp(8), 0);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label, -1, -1);
            setForeground(new RippleDrawable(ColorStateList.valueOf(0x447f776f), null, null));
            setFocusable(true);
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.round(width * 54f / 85.6f), MeasureSpec.EXACTLY));
        }
        void bind(Card card) {
            if (card == null) {
                PhotoImages.clear(artwork);
                setVisibility(INVISIBLE);
                return;
            }
            setVisibility(VISIBLE);
            if (card.frontPhoto.isEmpty()) {
                PhotoImages.clear(artwork);
                boolean plain = "plain".equals(card.style);
                artwork.setBackgroundColor(plain ? WalletScreen.SURFACE : Color.TRANSPARENT);
                artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
                if (!plain) artwork.setImageResource(WalletScreen.art(card.style));
                label.setBackgroundColor(plain ? Color.TRANSPARENT : 0x44000000);
                label.setText(card.name);
                label.setVisibility(VISIBLE);
            } else {
                label.setVisibility(GONE);
                artwork.setBackgroundColor(WalletScreen.BASE);
                artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
                PhotoImages.showArtwork(artwork, CardPhotos.file(screen, card.frontPhoto), card.name);
            }
            setContentDescription(card.name + (card.category.isEmpty() ? "" : ", " + card.category));
            setOnClickListener(v -> {
                String key = TransferCodec.digest(card.key());
                int count = usage.getInt(key, 0);
                if (count < Integer.MAX_VALUE) usage.edit().putInt(key, count + 1).apply();
                open.accept(card);
            });
            setOnLongClickListener(v -> { remove.accept(card); return true; });
        }
    }
}
