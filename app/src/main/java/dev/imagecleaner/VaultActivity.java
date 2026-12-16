package dev.imagecleaner;

import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.List;

public final class VaultActivity extends Screen {
    private LinearLayout body;
    private Viewer viewer;
    private boolean unlocked;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        title("Encrypted vault");
        body = scroll();
        locked();
    }

    private void locked() {
        unlocked = false;
        body.removeAllViews();
        section(body, "PRIVATE STORAGE");
        body.addView(label("Original quality, encrypted on this device", 24, TEXT));
        gap(body, 12);
        body.addView(label("Use Save to vault on a photo or video. The public file stays visible "
                + "until you remove it separately. Restoring creates a new public copy.", 16, MUTED));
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
        body.removeAllViews();
        body.addView(button("Lock now", R.drawable.vault, false, this::locked));
        section(body, entries.size() + " ENCRYPTED FILES");
        if (entries.isEmpty()) body.addView(label("Inspect a file and tap Save to vault to add it here.", 16, MUTED));
        for (Vault.Entry entry : entries) {
            LinearLayout box = column();
            box.setBackground(shape(PANEL, 18));
            pad(box, 16, 16);
            box.addView(label(entry.name(), 18, TEXT));
            gap(box, 6);
            if (entry.size() < 0) {
                box.addView(label("Lock and unlock again. If this persists, the key or data may be unavailable.", 14, MUTED));
            } else {
                box.addView(label(size(entry.size()) + "  ·  " + entry.mime(), 14, MUTED));
                gap(box, 12);
                LinearLayout controls = row();
                fill(controls, button("View", 0, true, () -> preview(entry)));
                fill(controls, button("Restore", 0, false, () -> restore(entry)));
                controls.addView(tool(R.drawable.trash, "Destroy encrypted file", () -> destroy(entry)));
                box.addView(controls);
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

    private void restore(Vault.Entry entry) {
        String path = (entry.video() ? "Movies" : "Pictures") + "/Image Cleaner";
        confirm("Restore public copy?", "A verified copy will be visible in " + path
                + " and may be backed up by other apps. The vault copy stays encrypted.", "Restore",
                () -> task("Restoring and verifying…", false, stop -> {
                    try (SealedFile file = new Vault(this).open(entry.id())) {
                        return Exports.publish(library, file.name, file.mime, file.stream(), file.digest());
                    }
                }, uri -> note("Restored", "Verified a public copy in " + path + ".")));
    }

    private void destroy(Vault.Entry entry) {
        confirm("Destroy this vault key?", "Permanently removes this encrypted file and its individual "
                + "device key. You cannot undo this. Public originals and restored copies are separate.\n\n"
                + LIMITS, "Destroy", () -> task("Removing key and file…", false, stop -> {
            new Vault(this).destroy(entry.id());
            return true;
        }, ok -> {
            toast("Vault key and encrypted file removed");
            if (unlocked) load();
        }));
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
