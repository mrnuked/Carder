package ru.nukedo.cards;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.List;
import java.util.regex.Pattern;

public class MainActivity extends WalletScreen {
    private static final int EDIT = 19, TRANSFER = 20, RECOVER_CODE = 21;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9-]+/[A-Za-z0-9_.-]+");
    private WalletStore store;
    private String screen = "home";
    private Card selected;
    private int listIndex, listOffset;
    private ListView list;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new WalletStore(this);
        if (state != null) {
            screen = state.getString("screen", "home");
            listIndex = state.getInt("position");
            listOffset = state.getInt("offset");
            if ("detail".equals(screen) || "info".equals(screen)) {
                try {
                    for (Card c : store.all())
                        if (c.format.equals(state.getString("format")) && c.value.equals(state.getString("value")))
                            selected = c;
                } catch (IllegalStateException ignored) { /* home() displays the storage error and retry. */ }
            }
        }
        if ("settings".equals(screen)) settings();
        else if (selected != null && "info".equals(screen)) info(selected);
        else if (selected != null) detail(selected);
        else home();
    }
    private void listPosition() {
        if (list != null && list.getChildCount() > 0) {
            listIndex = list.getFirstVisiblePosition();
            listOffset = list.getChildAt(0).getTop();
        }
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        listPosition();
        out.putString("screen", screen);
        out.putInt("position", listIndex);
        out.putInt("offset", listOffset);
        if (selected != null) {
            out.putString("format", selected.format);
            out.putString("value", selected.value);
        }
    }
    private void begin(String where) {
        listPosition();
        list = null;
        screen = where;
        cashierLight("detail".equals(where));
        reset();
    }
    private void home() {
        begin("home");
        selected = null;
        heading(getString(R.string.app_name), null, this::settings);
        List<Card> cards;
        try { cards = store.all(); }
        catch (IllegalStateException e) {
            LinearLayout error = scrolling(true);
            TextView message = label(e.getMessage(), 18, TEXT, false);
            message.setGravity(Gravity.CENTER);
            error.addView(message);
            gap(error, 16);
            error.addView(action("Попробовать снова", true, this::home), WRAP, WRAP);
            return;
        }
        if (cards.isEmpty()) {
            LinearLayout empty = scrolling(true);
            ImageView fern = new ImageView(this);
            fern.setImageResource(R.mipmap.carder);
            empty.addView(fern, dp(100), dp(84));
            gap(empty, 20);
            TextView title = label("Пока нет карт", 24, TEXT, true);
            title.setGravity(Gravity.CENTER);
            empty.addView(title);
            gap(empty, 8);
            TextView hint = label("Добавьте первую скидочную карту\nили перенесите карты со старого телефона.", 16, MUTED, false);
            hint.setGravity(Gravity.CENTER);
            empty.addView(hint);
            gap(empty, 14);
            empty.addView(action("Перенести карты", false, () -> transfer("import")), WRAP, WRAP);
        } else {
            list = new ListView(this);
            list.setDivider(null);
            list.setDividerHeight(dp(8));
            list.setSelector(android.R.color.transparent);
            list.setVerticalScrollBarEnabled(false);
            list.setItemsCanFocus(true);
            list.setAdapter(new CardCollection(this, cards, this::detail, this::remove));
            page.addView(list, weighted());
            list.setSelectionFromTop(Math.min(listIndex,list.getCount()-1), listOffset);
        }
        gap(page, shortScreen() ? 8 : 14);
        page.addView(action("＋  Добавить карту", true, () ->
                startActivityForResult(new Intent(this, CardEditorActivity.class), EDIT)), FULL, WRAP);
    }
    private void detail(Card card) {
        selected = card;
        begin("detail");
        heading(card.name, this::home, null);
        LinearLayout body = scrolling(false);
        if ("PHOTO".equals(card.format)) {
            if (!card.frontPhoto.isEmpty() && !card.backPhoto.isEmpty()) cashierCover(body, card);
            showSide(body,card,false);
            if (card.backPhoto.isEmpty()) showSide(body,card,true);
            gap(body,10);
            TextView hint=label("Карта сохранена без штрихкода",16,MUTED,false);
            hint.setGravity(Gravity.CENTER);
            body.addView(hint,FULL,WRAP);
            if (!card.printedNumber.isEmpty()) {
                TextView number = label(card.printedNumber, 22, TEXT, true);
                number.setGravity(Gravity.CENTER);
                number.setTextIsSelectable(true);
                body.addView(number, FULL, WRAP);
            }
            if (!card.frontPhoto.isEmpty() || !card.backPhoto.isEmpty()) {
                gap(body,14);
                body.addView(action("Распознать код с фото",true,() -> edit(card,true)),FULL,WRAP);
            }
            cardActions(body,card);
            return;
        }
        FrameLayout cover = cashierCover(body, card);
        gap(body, shortScreen() ? 12 : 20);
        LinearLayout paper = column();
        paper.setGravity(Gravity.CENTER);
        paper.setPadding(dp(8), dp(10), dp(8), dp(12));
        paper.setBackground(rounded(Color.WHITE, 16));
        boolean square = BarcodeImages.isSquare(card.format);
        int codeHeight = square ? Math.min(widthDp()-68, shortScreen() ? 175 : 256)
                : shortScreen() ? 84 : 126;
        BarcodePanel code = new BarcodePanel(this, card.format, card.value);
        paper.addView(code, FULL, dp(codeHeight));
        String numberText = !card.printedNumber.isEmpty() || PrintedCardNumber.isSeparate(card.format, card.value)
                ? card.printedNumber : card.value;
        if (!numberText.isEmpty()) {
            TextView number = label(numberText, BarcodeImages.isMatrix(card.format) ? 16 : 22, Color.BLACK, false);
            number.setGravity(Gravity.CENTER);
            number.setTypeface(android.graphics.Typeface.MONOSPACE);
            number.setTextIsSelectable(true);
            paper.addView(number, FULL, WRAP);
        }
        body.addView(paper, FULL, WRAP);
        if (square && shortScreen()) {
            View viewport = (View) body.getParent();
            viewport.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                int captionAndPadding = paper.getMeasuredHeight() - code.getMeasuredHeight();
                int available = b - t - dp(12) - captionAndPadding;
                int symbolHeight = Math.min(dp(codeHeight), Math.max(dp(128), available - dp(72)));
                int coverHeight = Math.max(dp(50), Math.min(dp(110), available - symbolHeight));
                if (cover.getLayoutParams().height != coverHeight || code.getLayoutParams().height != symbolHeight) {
                    cover.getLayoutParams().height = coverHeight;
                    code.getLayoutParams().height = symbolHeight;
                    body.post(() -> { cover.requestLayout(); code.requestLayout(); });
                }
            });
        }
        paper.setOnLongClickListener(v -> { remove(card); return true; });
        cardActions(body,card);
    }
    private void cardActions(LinearLayout body,Card card) {
        gap(body,shortScreen() ? 8 : 18);
        body.addView(action("Оборот и данные",false,() -> info(card)),FULL,WRAP);
    }

    private FrameLayout cashierCover(LinearLayout body, Card card) {
        FrameLayout cover = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = MeasureSpec.getSize(widthSpec);
                int height = Math.round(width * 54f / 85.6f);
                if (shortScreen()) height = Math.min(height, dp(110));
                if (MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) height = MeasureSpec.getSize(heightSpec);
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        };
        cover.setContentDescription("Обложка карты");
        cover.setBackground(rounded(SURFACE, 16));
        cover.setClipToOutline(true);
        if (!card.frontPhoto.isEmpty() || !"plain".equals(card.style)) {
            ImageView image = new ImageView(this);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.addView(image,FULL,FULL);
            if (!card.frontPhoto.isEmpty()) PhotoImages.showArtwork(image,CardPhotos.file(this,card.frontPhoto),card.name);
            else image.setImageResource(art(card.style));
        } else {
            TextView wordmark = label(card.name,26,TEXT,true);
            wordmark.setGravity(Gravity.CENTER);
            wordmark.setMaxLines(2);
            wordmark.setPadding(dp(20),0,dp(20),0);
            cover.addView(wordmark,FULL,FULL);
        }
        body.addView(cover,FULL,WRAP);
        return cover;
    }

    private void edit(Card card,boolean recover) {
        Intent intent = new Intent(this,CardEditorActivity.class);
        intent.putExtra("originalFormat",card.format);
        intent.putExtra("originalValue",card.value);
        intent.putExtra(CardEditorActivity.EXTRA_RECOVER,recover);
        startActivityForResult(intent,recover ? RECOVER_CODE : EDIT);
    }
    private void info(Card card) {
        selected=card;
        begin("info");
        heading(card.name,() -> detail(card),null);
        LinearLayout body=scrolling(false);
        body.addView(action("Редактировать карту",true,() -> edit(card,false)),FULL,WRAP);
        if (!card.pin.isEmpty()) {
            gap(body,18);
            body.addView(label("PIN карты",16,MUTED,false));
            TextView secret=label(card.pin,24,TEXT,true);
            secret.setTextIsSelectable(true);
            body.addView(secret);
        }
        showSide(body,card,false);
        if (!card.backText.isEmpty()) {
            gap(body,16);
            body.addView(label("Текст с оборота",16,MUTED,false));
            gap(body,6);
            TextView text=label(card.backText,17,TEXT,false);
            text.setTextIsSelectable(true);
            body.addView(text,FULL,WRAP);
        }
        showSide(body,card,true);
        if (card.pin.isEmpty() && card.backText.isEmpty() && card.backPhoto.isEmpty() && card.frontPhoto.isEmpty()) {
            gap(body,18);
            body.addView(label("При редактировании можно добавить фотографии и данные оборота.",16,MUTED,false));
        }
    }
    private void showSide(LinearLayout body,Card card,boolean front) {
        String ref=front ? card.frontPhoto : card.backPhoto;
        if (ref.isEmpty()) return;
        String caption=front ? "Лицевая сторона" : "Оборот карты";
        gap(body,14);
        body.addView(label(caption,16,MUTED,false));
        gap(body,6);
        ImageView image=new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("Увеличить · "+caption);
        body.addView(image,FULL,dp(Math.min(235,(int)((widthDp()-32)*.63f))));
        PhotoImages.show(image,CardPhotos.file(this,ref),720);
        image.setOnClickListener(v -> startActivity(new Intent(this,PhotoViewerActivity.class)
                .putExtra("photo",ref).putExtra("front",front)));
    }
    private void remove(Card card) {
        new AlertDialog.Builder(this).setTitle("Удалить карту «" + card.name + "»?")
                .setMessage("Карта будет удалена с этого телефона.")
                .setNegativeButton("Отмена", null).setPositiveButton("Удалить", (dialog,which) -> {
                    try {
                        if (store.remove(card)) getSharedPreferences("card-usage", MODE_PRIVATE)
                                .edit().remove(TransferCodec.digest(card.key())).apply();
                        home();
                    }
                    catch (IllegalStateException e) { notice(e.getMessage()); }
                }).show();
    }
    private void settings() {
        begin("settings");
        heading("Настройки", this::home, null);
        LinearLayout body = scrolling(false);
        body.addView(label("Перенос карт", 23, TEXT, true));
        gap(body, 8);
        body.addView(label("QR передаёт номера, PIN и текст. Для переноса обеих фотографий сохраните коллекцию в файл.", 16, MUTED, false));
        gap(body, 18);
        body.addView(action("Показать QR для переноса", true, () -> transfer("export")), FULL, WRAP);
        gap(body, 8);
        body.addView(action("Принять карты", false, () -> transfer("import")), FULL, WRAP);
        gap(body,16);
        body.addView(action("Сохранить файл с фото",false,() -> transfer("backup")),FULL,WRAP);
        gap(body,8);
        body.addView(action("Восстановить из файла",false,() -> transfer("restore")),FULL,WRAP);
        gap(body, 32);
        body.addView(label("Обновления", 23, TEXT, true));
        gap(body, 8);
        body.addView(label(getString(R.string.app_name) + " · " + BuildConfig.VERSION_NAME, 16, MUTED, false));
        gap(body, 12);
        body.addView(action(getString(R.string.check_update), false, this::updates), FULL, WRAP);
        gap(body, 28);
        body.addView(label(getString(R.string.about_heading), 23, TEXT, true));
        gap(body, 12);
        body.addView(label(getString(R.string.about_description), 16, MUTED, false));
        gap(body, 16);
        body.addView(label(getString(R.string.about_data), 16, MUTED, false));
        gap(body, 16);
        addLinks(body, R.string.about_contact);
        if (BuildConfig.PLAY_DISTRIBUTION) {
            gap(body, 16);
            addLinks(body, R.string.privacy_link);
        }
    }
    private void addLinks(LinearLayout body, int textId) {
        TextView text = label("", 16, MUTED, false);
        text.setText(getText(textId));
        text.setLinkTextColor(CREAM);
        text.setMovementMethod(LinkMovementMethod.getInstance());
        body.addView(text, FULL, WRAP);
    }
    private void transfer(String mode) {
        Intent intent = new Intent(this, TransferActivity.class);
        intent.putExtra("mode",mode);
        startActivityForResult(intent, TRANSFER);
    }
    private void updates() {
        if (BuildConfig.PLAY_DISTRIBUTION) {
            openRelease("https://play.google.com/store/apps/details?id=" + getPackageName());
            return;
        }
        if (!BuildConfig.RELEASES_URL.isEmpty()) { openRelease(BuildConfig.RELEASES_URL); return; }
        EditText repository = new EditText(this);
        repository.setSingleLine(true);
        repository.setHint("владелец/репозиторий");
        repository.setText(getSharedPreferences("updates", MODE_PRIVATE).getString("repo",""));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Репозиторий обновлений")
                .setMessage("Укажите репозиторий издателя на GitHub. Откроется страница последнего релиза.")
                .setView(repository).setNegativeButton("Отмена",null).setPositiveButton("Открыть",null).create();
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(v -> {
            String repo = repository.getText().toString().trim();
            if (!REPO.matcher(repo).matches() || repo.endsWith("/.") || repo.endsWith("/..")) {
                repository.setError("Введите владельца и название через /"); return;
            }
            getSharedPreferences("updates",MODE_PRIVATE).edit().putString("repo",repo).apply();
            dialog.dismiss();
            openRelease("https://github.com/" + repo + "/releases/latest");
        }));
        dialog.show();
    }
    private void openRelease(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (ActivityNotFoundException e) { notice("На телефоне нет приложения для открытия ссылки."); }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == RECOVER_CODE && result == RESULT_OK) {
            if (data != null) {
                try {
                    for (Card card : store.all()) {
                        if (card.format.equals(data.getStringExtra(ScanActivity.EXTRA_FORMAT))
                                && card.value.equals(data.getStringExtra(ScanActivity.EXTRA_VALUE))) {
                            detail(card);
                            return;
                        }
                    }
                } catch (IllegalStateException ex) { notice(ex.getMessage()); }
            }
            home();
            return;
        }
        if ((request == EDIT || request == TRANSFER) && result == RESULT_OK) home();
    }
    @Override public void onBackPressed() {
        if ("info".equals(screen) && selected != null) detail(selected);
        else if (!"home".equals(screen)) home();
        else super.onBackPressed();
    }
}
