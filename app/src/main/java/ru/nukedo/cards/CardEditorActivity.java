package ru.nukedo.cards;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CardEditorActivity extends WalletScreen {
    static final String EXTRA_RECOVER = "recoverSavedCode";
    private static final int REVIEW = 0, BACK = 41, FRONT = 42, READING = 43, LIVE_CODE = 44;
    private static final String PHOTO = "PHOTO";

    private Card original;
    private File draftBack, draftFront;
    private String format = PHOTO, payload = "", lastSuggestedNumber = "";
    private boolean distinctPrintedNumber;
    private boolean recovering;
    private int stage;
    private Work work;

    private LinearLayout form, progress;
    private EditText name, number, pin, compactField;
    private Spinner category;
    private Button saveButton, liveScan;
    private TextView recoveryStatus;
    private ImageView backPreview, frontPreview;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String identity = getIntent().getStringExtra("originalValue");
        if (identity != null) {
            try {
                for (Card card : new WalletStore(this).all()) {
                    if (identity.equals(card.value) && card.format.equals(getIntent().getStringExtra("originalFormat"))) {
                        original = card;
                        break;
                    }
                }
            } catch (IllegalStateException ex) { notice(ex.getMessage()); }
            if (original == null) { notice("Исходная карта недоступна"); finish(); return; }
            format = original.format;
            payload = original.value;
            distinctPrintedNumber = !original.printedNumber.isEmpty();
            lastSuggestedNumber = separateNumber() ? original.printedNumber : original.value;
        }
        recovering = original != null && PHOTO.equals(original.format) && getIntent().getBooleanExtra(EXTRA_RECOVER,false);
        stage = original == null ? BACK : recovering ? READING : REVIEW;
        if (state != null) {
            stage = state.getInt("stage", stage);
            format = state.getString("format", format);
            payload = state.getString("payload", payload);
            distinctPrintedNumber = state.getBoolean("distinctPrintedNumber", distinctPrintedNumber);
            lastSuggestedNumber = state.getString("lastSuggestedNumber", lastSuggestedNumber);
            draftBack = temp(state.getString("back"));
            draftFront = temp(state.getString("front"));
        }
        work = (Work)getLastNonConfigurationInstance();
        if (work == null) work = new Work(getApplicationContext());
        buildReview(state);
        work.owner = this;
        if (stage == READING && !work.recognizing && !work.hasRead) {
            if (original == null && draftBack == null && draftFront == null) { notice("Снимок недоступен. Повторите съёмку."); finish(); return; }
            readPhotos();
        }
        updateScreen();
        work.deliver();
        if (state == null && stage == BACK) capture(BACK);
    }

    private void buildReview(Bundle state) {
        reset();
        heading(recovering ? "Проверка кода" : original == null ? "Новая карта" : "Редактировать карту", this::finish, null);
        form = scrolling(false);
        recoveryStatus = label("",16,TEXT,false);
        recoveryStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(recoveryStatus,FULL,WRAP);
        if (original == null) {
            frontPreview = new ImageView(this);
            frontPreview.setContentDescription("Обложка карты. Переснять лицевую сторону");
            frontPreview.setBackground(rounded(SURFACE,12));
            frontPreview.setClipToOutline(true);
            frontPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            frontPreview.setOnClickListener(v -> capture(FRONT));
            int height = dp(shortScreen() ? 76 : 110);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(Math.round(height*85.6f/54),height);
            size.gravity = Gravity.CENTER_HORIZONTAL;
            form.addView(frontPreview,size);
        }
        name = field("Название магазина","Например, Спортмастер",120,InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        gap(form,14);
        TextView categoryLabel = label("Категория",16,TEXT,true);
        form.addView(categoryLabel);
        gap(form,6);
        String selected = original == null ? "" : original.category;
        if (state != null) selected = state.getString("category",selected);
        List<String> options = CardCategories.options(original == null ? "" : original.category);
        category = new Spinner(this, Spinner.MODE_DROPDOWN);
        category.setId(View.generateViewId());
        category.setSaveEnabled(false);
        categoryLabel.setLabelFor(category.getId());
        category.setContentDescription("Категория");
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        category.setAdapter(adapter);
        category.setSelection(Math.max(0,options.indexOf(selected)));
        category.setMinimumHeight(dp(48));
        form.addView(category,FULL,WRAP);
        number = field("Номер карты","Номер на карте",4096,InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        liveScan = action("Считать код камерой",false,() ->
                startActivityForResult(new Intent(this,ScanActivity.class),LIVE_CODE));
        form.addView(liveScan,FULL,WRAP);
        pin = field("PIN карты","Если указан на карте",120,InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        gap(form,20);
        saveButton = action("Сохранить карту",true,this::save);
        form.addView(saveButton,FULL,WRAP);
        if (original != null) {
            name.setText(original.name);
            pin.setText(original.pin);
            gap(form,16);
            LinearLayout photos = new LinearLayout(this);
            backPreview = side(photos,false);
            frontPreview = side(photos,true);
            form.addView(photos,FULL,WRAP);
        }
        number.setText(lastSuggestedNumber);
        if (state != null) {
            name.setText(state.getString("name", ""));
            number.setText(state.getString("number", ""));
            pin.setText(state.getString("pin",""));
        }
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable s) { showCover(); }
        });
        progress = column();
        progress.setGravity(Gravity.CENTER);
        progress.addView(new ProgressBar(this),dp(40),dp(40));
        gap(progress,16);
        progress.addView(label("Распознаём карту…",18,TEXT,false));
        page.addView(progress,weighted());
    }

    private EditText field(String caption, String hint, int limit, int flags) {
        gap(form,14);
        TextView title = label(caption,16,TEXT,true);
        form.addView(title);
        gap(form,6);
        EditText input = new EditText(this);
        input.setId(View.generateViewId());
        input.setSaveEnabled(false);
        title.setLabelFor(input.getId());
        input.setHint(hint);
        input.setTextColor(TEXT); input.setHintTextColor(MUTED); input.setTextSize(16);
        input.setMinHeight(dp(48));
        input.setPadding(dp(14),dp(10),dp(14),dp(10));
        input.setBackground(rounded(SURFACE,12));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | flags);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        form.addView(input,FULL,WRAP);
        return input;
    }

    private ImageView side(LinearLayout row, boolean front) {
        LinearLayout cell = column();
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(5),dp(6),dp(5),dp(6));
        cell.setBackground(rounded(SURFACE,12));
        String title = front ? "Лицевая сторона" : "Оборот";
        cell.setContentDescription("Изменить фото · " + title);
        cell.setFocusable(true);
        cell.setOnClickListener(v -> capture(front ? FRONT : BACK));
        ImageView photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cell.addView(photo,FULL,dp(shortScreen() ? 48 : 68));
        TextView caption = label(title,14,TEXT,false);
        caption.setGravity(Gravity.CENTER);
        cell.addView(caption,FULL,WRAP);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0,WRAP,1);
        if (front) size.leftMargin = dp(8);
        row.addView(cell,size);
        return photo;
    }

    private void showCover() {
        File front = draftFront != null ? draftFront : original == null ? null : CardPhotos.file(this,original.frontPhoto);
        frontPreview.setVisibility(front == null ? View.GONE : View.VISIBLE);
        PhotoImages.showArtwork(frontPreview,front,name.getText().toString());
    }

    private File temp(String path) {
        if (path == null) return null;
        try {
            File candidate = new File(path).getCanonicalFile();
            if (candidate.isFile() && candidate.getPath().startsWith(getCacheDir().getCanonicalPath() + File.separator))
                return candidate;
        } catch (IOException ignored) { }
        return null;
    }

    private void capture(int side) {
        Intent intent = new Intent(this,CardPhotoActivity.class);
        intent.putExtra(CardPhotoActivity.EXTRA_SIDE, side == FRONT ? "front" : "back");
        startActivityForResult(intent,side);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == LIVE_CODE) {
            if (result == RESULT_OK && data != null) {
                String type = data.getStringExtra(ScanActivity.EXTRA_FORMAT);
                String code = data.getStringExtra(ScanActivity.EXTRA_VALUE);
                if (TransferCodec.isTransfer(code)) notice("Для переноса коллекции откройте настройки.");
                else if (type != null && code != null && BarcodeImages.isValid(type,code)) {
                    useCode(type,code,number.getText().toString());
                    updateScreen();
                }
            }
            return;
        }
        if (request != BACK && request != FRONT) return;
        File photo = result == RESULT_OK && data != null ? temp(data.getStringExtra(CardPhotoActivity.EXTRA_PATH)) : null;
        if (photo == null) {
            if (result == RESULT_OK) notice("Не удалось открыть снимок. Повторите съёмку.");
            if (original != null || stage == REVIEW) return;
            if (data != null && data.getBooleanExtra(CardPhotoActivity.EXTRA_CLOSE,false)) {
                finish();
                return;
            }
            if (request == FRONT) {
                stage = BACK;
                capture(BACK);
            } else finish();
            return;
        }
        if (request == BACK) {
            discard(draftBack);
            draftBack = photo;
            if (original == null) {
                stage = FRONT;
                capture(FRONT);
                return;
            }
        } else {
            discard(draftFront);
            draftFront = photo;
            // A cover retake must not overwrite an already scanned code or a correction.
            if (stage == REVIEW && !PHOTO.equals(format)) { updateScreen(); return; }
        }
        if (draftBack == null && original == null) {
            notice("Повторите снимок оборота.");
            stage = BACK;
            capture(BACK);
            return;
        }
        stage = READING;
        updateScreen();
        readPhotos();
    }

    private void readPhotos() {
        File front = draftFront;
        if (front == null && original != null && PHOTO.equals(format)) front = CardPhotos.file(this,original.frontPhoto);
        File back = draftBack;
        if (back == null && original != null && PHOTO.equals(format)) back = CardPhotos.file(this,original.backPhoto);
        work.read(back,front);
    }

    private boolean separateNumber() { return distinctPrintedNumber || PrintedCardNumber.isSeparate(format,payload); }

    private void useCode(String type,String code,String printed) {
        String current = number.getText().toString();
        boolean edited = !current.equals(lastSuggestedNumber);
        boolean savedPrinted = original != null && !original.printedNumber.isEmpty();
        format = type;
        payload = code;
        String suggested = savedPrinted || edited ? current : printed;
        String confirmed = PrintedCardNumber.confirmedSerial(type,code,suggested);
        if (!confirmed.isEmpty() && !edited && (!savedPrinted || recovering)) suggested = confirmed;
        distinctPrintedNumber = !suggested.isEmpty() && !suggested.equals(code);
        String display = separateNumber() ? suggested : code;
        if (!edited) {
            number.setText(display);
            lastSuggestedNumber = display;
        }
    }

    private void recognized(BackRecognition.Result result) {
        if (result != null) {
            String printed = PrintedCardNumber.from(result.text);
            if (!result.value.isEmpty() && !TransferCodec.isTransfer(result.value)) useCode(result.format,result.value,printed);
            else if (PHOTO.equals(format) && number.length() == 0 && !printed.isEmpty()) {
                number.setText(printed);
                lastSuggestedNumber = printed;
            }
            if (pin.length() == 0 && (original == null || original.pin.isEmpty()) && !result.pin.isEmpty())
                pin.setText(result.pin);
        }
        stage = REVIEW;
        if (PHOTO.equals(format) && original == null) notice("Код не распознан. На кассе можно показать фото карты.");
        updateScreen();
    }

    private void updateScreen() {
        boolean review = stage == REVIEW;
        page.setVisibility(review || stage == READING ? View.VISIBLE : View.INVISIBLE);
        for (int i = 0; i < page.getChildCount(); i++) {
            View child = page.getChildAt(i);
            boolean visible = child == progress ? stage == READING : review;
            child.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        boolean editable = !work.saving;
        boolean missing = PHOTO.equals(format);
        recoveryStatus.setVisibility(recovering && review ? View.VISIBLE : View.GONE);
        if (recovering) recoveryStatus.setText(missing ? "Код со снимка не прочитан. Можно навести камеру на код крупнее."
                : "Код распознан. Проверьте номер и сохраните карту.");
        liveScan.setVisibility(missing && review ? View.VISIBLE : View.GONE);
        liveScan.setEnabled(editable);
        saveButton.setEnabled(editable);
        name.setEnabled(editable); category.setEnabled(editable);
        number.setEnabled(editable); pin.setEnabled(editable);
        number.setHint(BarcodeImages.isMatrix(format) && separateNumber() ? "Код считан · номер необязателен" : "Номер на карте");
        if (review) showCover();
        frontPreview.setEnabled(editable);
        if (original != null) {
            File back = draftBack != null ? draftBack : CardPhotos.file(this,original.backPhoto);
            backPreview.setVisibility(back == null ? View.GONE : View.VISIBLE);
            PhotoImages.show(backPreview,back,320);
            for (ImageView view : new ImageView[]{backPreview,frontPreview}) {
                ((View)view.getParent()).setMinimumHeight(dp(48));
                ((View)view.getParent()).setEnabled(editable);
            }
        }
    }

    private String selectedCategory() {
        return category.getSelectedItemPosition() > 0 ? (String)category.getSelectedItem() : "";
    }

    private void save() {
        if (work.saving || stage != REVIEW) return;
        if (name.getText().toString().trim().isEmpty()) {
            name.setError("Введите название магазина"); name.requestFocus(); return;
        }
        String entered = number.getText().toString();
        boolean separate = separateNumber();
        final String code = separate ? payload : entered;
        if (separate && entered.length() > 120) {
            number.setError("Номер карты может занимать до 120 символов"); number.requestFocus(); return;
        }
        if (!PHOTO.equals(format) && !BarcodeImages.isValid(format,code)) {
            number.setError("Проверьте номер по карте"); number.requestFocus(); return;
        }
        final String printed = separate ? entered : "";
        final String title = name.getText().toString(), group = selectedCategory(), secret = pin.getText().toString();
        final Card old = original;
        final File front = draftFront, back = draftBack;
        final String codeFormat = format;
        Work job = work;
        job.saving = true;
        updateScreen();
        job.executor.execute(() -> {
            try {
                new WalletStore(job.context).saveScan(old,title,group,codeFormat,code,secret,
                        old == null ? "" : old.backText,front,back,printed);
                job.main.post(() -> {
                    job.saving = false;
                    job.saved = true;
                    if (recovering) job.savedKey = new Intent().putExtra(ScanActivity.EXTRA_FORMAT,codeFormat)
                            .putExtra(ScanActivity.EXTRA_VALUE,PHOTO.equals(codeFormat) ? old.value : code);
                    job.deliver();
                });
            } catch (RuntimeException ex) {
                job.main.post(() -> { job.saving = false; job.error = ex.getMessage(); job.deliver(); });
            }
        });
    }

    private static void discard(File file) { if (file != null) file.delete(); }

    @Override public Object onRetainNonConfigurationInstance() { return work; }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (form == null) return;
        state.putInt("stage",stage);
        state.putString("format",format);
        state.putString("payload",payload);
        state.putBoolean("distinctPrintedNumber",distinctPrintedNumber);
        state.putString("lastSuggestedNumber",lastSuggestedNumber);
        state.putString("name",name.getText().toString());
        state.putString("category",selectedCategory());
        state.putString("number",number.getText().toString());
        state.putString("pin",pin.getText().toString());
        if (draftBack != null) state.putString("back",draftBack.getPath());
        if (draftFront != null) state.putString("front",draftFront.getPath());
    }

    @Override protected void onDestroy() {
        if (work != null) {
            if (work.owner == this) work.owner = null;
            if (!isChangingConfigurations()) {
                if (isFinishing()) {
                    File back = draftBack, front = draftFront;
                    work.executor.execute(() -> { discard(back); discard(front); });
                }
                work.executor.shutdown();
            }
        }
        super.onDestroy();
    }

    private static final class Work {
        final Context context;
        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        CardEditorActivity owner;
        BackRecognition.Result result;
        String error;
        Intent savedKey;
        boolean recognizing, hasRead, saving, saved;
        Work(Context context) { this.context = context; }

        void read(File back, File front) {
            recognizing = true;
            hasRead = false;
            executor.execute(() -> {
                BackRecognition.Result read = null;
                try { read = BackRecognition.recognize(context,back,front); }
                catch (IOException | RuntimeException ignored) { /* The full photograph remains available at checkout. */ }
                BackRecognition.Result complete = read;
                main.post(() -> {
                    recognizing = false;
                    hasRead = true;
                    result = complete;
                    deliver();
                });
            });
        }

        void deliver() {
            if (owner == null || owner.isFinishing()) return;
            if (hasRead && owner.stage == READING) owner.recognized(result);
            if (error != null) {
                owner.updateScreen();
                owner.notice(error);
                error = null;
            }
            if (saved) { saved = false; owner.setResult(RESULT_OK,savedKey); owner.finish(); }
        }
    }

    @Override void onKeyboardInsets(boolean visible, int pixels) {
        if (form == null || stage != REVIEW) return;
        View focus = getCurrentFocus();
        EditText next = visible && shortScreen() && focus instanceof EditText
                && (compactField != null || pixels < dp(190)) ? (EditText)focus : null;
        if (next == compactField) return;
        if (compactField != null) compactField.setPadding(dp(14),dp(10),dp(14),dp(10));
        compactField = next;
        boolean editing = next != null;
        page.getChildAt(0).setVisibility(editing ? View.GONE : View.VISIBLE);
        page.getChildAt(1).setVisibility(editing ? View.GONE : View.VISIBLE);
        page.setPadding(dp(16),editing ? 0 : dp(4),dp(16),editing ? 0 : dp(6));
        for (int i = 0; i < form.getChildCount(); i++) {
            View child = form.getChildAt(i);
            child.setVisibility(!editing || child == next ? View.VISIBLE : View.GONE);
        }
        if (editing) {
            next.setPadding(dp(12),0,dp(12),0);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            ((ScrollView)form.getParent()).scrollTo(0,0);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            updateScreen();
        }
    }
}
