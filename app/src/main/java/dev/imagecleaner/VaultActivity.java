package dev.imagecleaner;

import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class VaultActivity extends Screen {
    private LinearLayout body;
    private Viewer viewer;
    private boolean unlocked;
    private final Set<Vault.Entry> selection = new LinkedHashSet<>();
    private FileActions actions;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        title("Encrypted vault");
        body = scroll();
        actions = new FileActions(this, true, () -> review(false), () -> review(true));
        locked();
    }

    private void locked() {
        unlocked = false;
        selection.clear();
        actions.bar.setVisibility(View.GONE);
        body.removeAllViews();
        section(body, "PRIVATE STORAGE");
        body.addView(label("Original quality, encrypted on this device", 24, TEXT));
        gap(body, 12);
        body.addView(label("In the library, tap files and choose HIDE. Unlock here to view hidden files, "
                + "select them and choose DELETE or UNHIDE.", 16, MUTED));
        gap(body, 18);
        body.addView(button("Unlock with screen lock", R.drawable.vault, true, () -> unlock(() -> {
            unlocked = true;
            load();
        })));
        section(body, "RECOVERY");
        body.addView(label(Vault.WARNING, 15, MUTED));
    }

    private void load() {
        task("Opening vault…", true, stop -> new Vault(this).list(), this::render);
    }

    private void render(List<Vault.Entry> entries) {
        if (!unlocked) return;
        selection.clear();
        actions.count(0);
        actions.bar.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        body.removeAllViews();
        body.addView(button("Lock now", R.drawable.vault, false, this::locked));
        section(body, entries.size() + " ENCRYPTED FILES");
        if (entries.isEmpty()) body.addView(label("Select photos or videos in the library and tap HIDE.", 16, MUTED));
        else body.addView(label("Tap a file to select it. Tap again to deselect.", 15, MUTED));
        gap(body, 10);
        for (Vault.Entry entry : entries) {
            LinearLayout box = row();
            box.setBackground(shape(PANEL, 18));
            pad(box, 12, 12);
            LinearLayout info = column();
            info.addView(label(entry.name(), 17, TEXT));
            gap(info, 6);
            if (entry.size() < 0) {
                info.addView(label("Lock and unlock again. If this persists, the key or data may be unavailable.", 14, MUTED));
                fill(box, info);
            } else {
                ImageView mark = symbol(R.drawable.check, MINT);
                mark.setVisibility(View.INVISIBLE);
                box.addView(mark, dp(24), dp(24));
                gap(box, 10);
                info.addView(label(size(entry.size()) + "  ·  " + entry.mime(), 14, MUTED));
                fill(box, info);
                gap(box, 8);
                box.addView(button("View", 0, false, () -> preview(entry)));
                click(box, () -> {
                    if (!selection.add(entry)) selection.remove(entry);
                    boolean selected = selection.contains(entry);
                    box.setSelected(selected);
                    mark.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
                    box.setBackground(shape(selected ? SELECT : PANEL, 18));
                    actions.count(selection.size());
                });
            }
            body.addView(box);
            gap(body, 10);
        }
    }

    private void preview(Vault.Entry entry) {
        if (entry.video()) {
            task("Opening video…", false, stop -> new Vault(this).open(entry.id()), file -> {
                if (!unlocked) {
                    try { file.close(); } catch (IOException ignored) {}
                    return;
                }
                viewer = new Viewer(this);
                viewer.video(null, file);
            });
        } else {
            task("Opening image…", true, stop -> {
                try (SealedFile file = new Vault(this).open(entry.id())) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeStream(file.stream(), null, opts);
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = 1;
                    while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2400)
                        opts.inSampleSize *= 2;
                    Bitmap image = BitmapFactory.decodeStream(file.stream(), null, opts);
                    if (image == null) throw new IOException();
                    return image;
                }
            }, bitmap -> {
                if (!unlocked) return;
                viewer = new Viewer(this);
                viewer.image(bitmap);
            });
        }
    }

    private void review(boolean unhide) {
        List<Vault.Entry> files = List.copyOf(selection);
        if (files.isEmpty()) {
            toast("Tap files to select them first.");
            return;
        }
        String count = files.size() == 1 ? "this vault file" : files.size() + " vault files";
        StringBuilder text = new StringBuilder(unhide
                ? "Make the selected files public in Pictures/Image Cleaner or Movies/Image Cleaner. "
                  + "Other apps may back them up. Each vault copy will be removed only after the public file is verified."
                : "Permanently delete the selected encrypted files and their individual keys. This cannot be undone. "
                  + "Any public copies remain.\n\n" + LIMITS);
        for (Vault.Entry entry : files) text.append("\n\n").append(entry.name()).append(" · ").append(size(entry.size()));
        confirm((unhide ? "Unhide " : "Delete ") + count + "?", text.toString(),
                unhide ? "Unhide" : "Delete now", () -> apply(files, unhide));
    }

    private void apply(List<Vault.Entry> files, boolean unhide) {
        task(unhide ? "Publishing and verifying…" : "Removing keys and files…", false, stop -> {
            Vault vault = new Vault(this);
            int failed = 0;
            for (Vault.Entry entry : files) {
                stop.throwIfCanceled();
                try {
                    if (unhide) vault.unhide(library, entry);
                    else vault.destroy(entry.id());
                } catch (Exception e) {
                    failed++;
                }
            }
            return failed;
        }, failed -> {
            if (!unlocked) return;
            if (failed == 0) toast((unhide ? "Unhidden" : "Deleted from vault") + " · " + files.size());
            else note("Check your files", failed + " of " + files.size() + " actions could not be confirmed. "
                    + "Check the vault and public folders before trying again.");
            load();
        });
    }

    @Override protected void onStop() {
        if (viewer != null) viewer.close();
        viewer = null;
        if (unlocked) {
            locked();
            finish();
        }
        super.onStop();
    }
}
