package dev.imagecleaner;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.biometrics.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.*;

abstract class Screen extends Activity {
    static final int BG = 0xff101517, PANEL = 0xff1d2528, SELECT = 0xff25453d,
            TEXT = 0xfff4f6f4, MUTED = 0xffafbdbd, MINT = 0xffa0e7c5, RED = 0xffffaaa2,
            INK = 0xff0c3124;
    static final String LIMITS = "Deletion can be permanent and may sync to other devices. "
            + "Image Cleaner cannot guarantee complete erasure. Thumbnails, edited or compressed "
            + "copies, app caches, trash, cloud backups and flash storage remnants may survive. "
            + "Only accessible files can be checked.";
    static final String REVIEW = "Check the trash and backups in each gallery, cloud account and "
            + "messaging app. Check linked devices, SD cards and shared albums separately. "
            + "An empty result does not prove that every copy is gone.";
    static final int MATCH = -1, WRAP = -2;
    LinearLayout root;
    Library library;
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    CancellationSignal current;
    private AlertDialog progress;
    private TextView progressText;
    private CancellationSignal auth;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        library = new Library(this);
        root = column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
    }

    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    LinearLayout row() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    void pad(View v, int x, int y) { v.setPadding(dp(x), dp(y), dp(x), dp(y)); }

    void gap(LinearLayout box, int size) { box.addView(new Space(this), dp(size), dp(size)); }

    void fill(LinearLayout box, View child) {
        boolean horizontal = box.getOrientation() == LinearLayout.HORIZONTAL;
        box.addView(child, new LinearLayout.LayoutParams(horizontal ? 0 : MATCH, horizontal ? WRAP : 0, 1));
    }

    LinearLayout scroll() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout box = column();
        pad(box, 18, 12);
        scroll.addView(box, MATCH, WRAP);
        fill(root, scroll);
        return box;
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(size);
        v.setIncludeFontPadding(false);
        v.setLineSpacing(dp(2), 1);
        if (size >= 20) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    TextView single(String text, int size, int color) {
        TextView v = label(text, size, color);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    Drawable icon(int res, int color) {
        Drawable d = getDrawable(res).mutate();
        d.setTint(color);
        return d;
    }

    void click(View v, Runnable action) {
        v.setForeground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33a0e7c5),
                null, shape(Color.WHITE, 14)));
        v.setFocusable(true);
        v.setOnClickListener(view -> action.run());
    }

    ImageView symbol(int res, int tint) {
        ImageView view = new ImageView(this);
        view.setImageDrawable(icon(res, tint));
        return view;
    }

    ImageView tool(int res, String title, Runnable action) {
        ImageView v = symbol(res, TEXT);
        v.setContentDescription(title);
        v.setTooltipText(title);
        pad(v, 12, 12);
        v.setMinimumWidth(dp(48));
        v.setMinimumHeight(dp(48));
        click(v, action);
        return v;
    }

    TextView button(String name, int res, boolean primary, Runnable action) {
        int color = primary ? INK : MINT;
        TextView v = label(name, 15, color);
        v.setGravity(Gravity.CENTER);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setMinHeight(dp(48));
        v.setBackground(shape(primary ? MINT : PANEL, 16));
        pad(v, 14, 11);
        if (res != 0) {
            v.setCompoundDrawablePadding(dp(8));
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(icon(res, color), null, null, null);
        }
        click(v, action);
        return v;
    }

    LinearLayout title(String text) {
        LinearLayout bar = row();
        pad(bar, 6, 6);
        bar.addView(tool(R.drawable.back, "Back", this::finish));
        fill(bar, single(text, 21, TEXT));
        root.addView(bar);
        return bar;
    }

    void section(LinearLayout box, String name) {
        gap(box, 20);
        TextView v = label(name, 14, MINT);
        v.setLetterSpacing(0.06f);
        box.addView(v);
        gap(box, 9);
    }

    AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(this).setTitle(title);
    }

    AlertDialog show(AlertDialog.Builder builder) {
        AlertDialog d = builder.create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        return d;
    }

    void note(String title, String message) {
        show(dialog(title).setMessage(message).setPositiveButton("OK", null));
    }

    void confirm(String title, String message, String button, Runnable action) {
        show(dialog(title).setMessage(message).setNegativeButton("Cancel", null)
                .setPositiveButton(button, (d, which) -> action.run()));
    }

    void disclaimer() { note("Deletion limits", LIMITS + "\n\n" + REVIEW); }

    void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    void post(Runnable update) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) update.run();
        });
    }

    void progress(String text) {
        post(() -> { if (progress != null) progressText.setText(text); });
    }

    interface Job<T> { T run(CancellationSignal stop) throws Exception; }

    <T> void task(String name, boolean cancelable, Job<T> job, Consumer<T> success) {
        if (current != null) return;
        CancellationSignal stop = new CancellationSignal();
        current = stop;
        LinearLayout line = row();
        pad(line, 24, 22);
        line.addView(new ProgressBar(this), dp(28), dp(28));
        gap(line, 16);
        progressText = label(name, 16, TEXT);
        fill(line, progressText);
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setView(line).setCancelable(cancelable);
        if (cancelable) builder.setNegativeButton("Cancel", (d, i) -> stop.cancel())
                .setOnCancelListener(d -> stop.cancel());
        progress = show(builder);
        worker.execute(() -> {
            try {
                T value = job.run(stop);
                post(() -> {
                    endTask();
                    if (!stop.isCanceled()) success.accept(value);
                });
            } catch (Exception e) {
                post(() -> {
                    endTask();
                    if (!stop.isCanceled()) note("Couldn’t finish", e instanceof UserError
                            ? e.getMessage() : "Check file access, free space and your device lock, then try again. "
                            + "No original is removed automatically.");
                });
            }
        });
    }

    private void endTask() {
        current = null;
        if (progress != null) progress.dismiss();
        progress = null;
    }

    static class UserError extends IOException {
        UserError(String message) { super(message); }
    }

    void unlock(Runnable action) {
        if (!getSystemService(KeyguardManager.class).isDeviceSecure()) {
            note("Set a screen lock first", "The vault requires a device PIN, password or pattern.");
            return;
        }
        auth = new CancellationSignal();
        new BiometricPrompt.Builder(this).setTitle("Unlock Image Cleaner")
                .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(auth, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        post(action);
                    }
                    @Override public void onAuthenticationError(int code, CharSequence error) {
                        post(() -> toast("Vault locked"));
                    }
                });
    }

    String size(long bytes) {
        return bytes < 0 ? "Unknown size" : android.text.format.Formatter.formatFileSize(this, bytes);
    }

    void inspect(MediaItem item) { inspect(item.uri); }

    void inspect(android.net.Uri uri) {
        if (uri != null && "content".equals(uri.getScheme())) {
            startActivity(new Intent(this, InspectActivity.class).setData(uri));
        } else toast("Choose a file shared by an Android content provider.");
    }

    @Override protected void onDestroy() {
        if (auth != null) auth.cancel();
        if (current != null) current.cancel();
        endTask();
        worker.shutdownNow();
        super.onDestroy();
    }
}
