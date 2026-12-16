package dev.imagecleaner;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.DateFormat;
import java.util.*;

public final class InspectActivity extends Screen {
    private static final int LOCATION = 11, DELETE = 12, TRASH = 13;
    private MediaItem item;
    private LinearLayout body;
    private Viewer viewer;
    private String pendingHash;
    private ThumbnailCheck.Reference reference;
    private boolean removed, trashed;

    // Keep a post-removal check through rotation, without saving file details to disk.
    private record Removal(MediaItem target, String hash, ThumbnailCheck.Reference preview,
                           boolean removed, boolean trashed) {}

    @Override public Object onRetainNonConfigurationInstance() {
        return pendingHash == null ? null : new Removal(item, pendingHash, reference, removed, trashed);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        title("File inspector").addView(tool(R.drawable.shield, "Deletion limits", this::disclaimer));
        body = scroll();
        Uri uri = getIntent().getData();
        if (uri == null || !"content".equals(uri.getScheme())) { finish(); return; }
        if (getLastNonConfigurationInstance() instanceof Removal prior) {
            item = prior.target;
            pendingHash = prior.hash;
            reference = prior.preview;
            if (prior.removed) report(prior.trashed);
            else render();
            return;
        }
        body.addView(label("Reading file…", 17, MUTED));
        worker.execute(() -> {
            try {
                MediaItem media = library.inspect(uri);
                if (!media.video() && !media.mime.startsWith("image/")) throw new IOException();
                post(() -> {
                    item = media;
                    render();
                });
            } catch (Exception e) {
                post(() -> {
                    body.removeAllViews();
                    body.addView(label("Can’t open this item. Check access or choose it again from its provider.", 18, TEXT));
                });
            }
        });
    }

    private void field(LinearLayout box, String label, String value) {
        if (value == null) return;
        LinearLayout row = row();
        pad(row, 0, 7);
        row.addView(label(label, 14, MUTED), dp(114), WRAP);
        fill(row, label(value, 15, TEXT));
        box.addView(row);
    }

    private void render() {
        body.removeAllViews();
        FrameLayout preview = new FrameLayout(this);
        preview.setBackground(shape(PANEL, 20));
        preview.setClipToOutline(true);
        ImageView image = new ImageView(this);
        preview.addView(image, MATCH, MATCH);
        if (item.video()) {
            ImageView play = symbol(R.drawable.play, TEXT);
            play.setBackground(shape(0xc0101517, 30));
            pad(play, 12, 12);
            preview.addView(play, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        }
        preview.setContentDescription(item.video() ? "Play video" : "View image");
        body.addView(preview, MATCH, dp(230));
        gap(body, 15);
        body.addView(label(item.name, 22, TEXT));
        gap(body, 6);
        body.addView(label(size(item.size) + "   /   " + item.mime, 15, MUTED));
        section(body, "LOCATION");
        body.addView(label(item.location(), 17, TEXT));
        String localPath = library.localPath(item);
        if (localPath != null) {
            gap(body, 6);
            body.addView(label(localPath, 14, MUTED));
        }
        if (item.folder == null) {
            gap(body, 7);
            body.addView(label("The provider did not expose a folder. This may be local or remote. "
                    + "Check for matching files to find accessible paths.", 14, MUTED));
        }
        gap(body, 14);
        body.addView(button("Find matching files", R.drawable.copies, true, () -> find(null, false)));
        gap(body, 9);
        TextView thumbnails = button("Check for thumbnails", R.drawable.scan, false, this::thumbnails);
        thumbnails.setVisibility(View.GONE);
        body.addView(thumbnails);
        gap(body, 9);
        body.addView(button("Save to vault", R.drawable.vault, false, this::save));
        if (!item.video()) {
            gap(body, 9);
            body.addView(button("Compress a copy", R.drawable.inward, false, this::compress));
        }
        if (item.media() || item.canDeleteDocument) {
            gap(body, 9);
            TextView delete = button("Remove file…", R.drawable.trash, false, () -> removal(null));
            delete.setTextColor(RED);
            body.addView(delete);
        } else {
            gap(body, 10);
            body.addView(label("Read-only here. Delete in the source app or inspect a matching library file.", 14, MUTED));
        }
        section(body, "SOURCE");
        field(body, "Provider", item.uri.getAuthority());
        field(body, "Owner app", item.owner == null ? "Not disclosed" : item.owner);
        field(body, "Modified", item.modified <= 0 ? null :
                DateFormat.getDateTimeInstance().format(new Date(item.modified)));
        field(body, "Access", item.media() ? "System media library" : item.canDeleteDocument
                ? "Document with delete access" : "Provider selection");
        field(body, "Content URI", item.uri.toString());
        section(body, item.video() ? "VIDEO METADATA" : "IMAGE & EXIF");
        LinearLayout details = column();
        body.addView(details);
        body.addView(label("Missing details may be absent or withheld by Android or the provider.", 14, MUTED));
        if (item.media() && !library.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            gap(body, 12);
            body.addView(button("Request original metadata", 0, false, () -> requestPermissions(
                    new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION}, LOCATION)));
        }
        gap(body, 20);
        worker.execute(() -> {
            Bitmap bitmap = Preview.decode(library, item, 1600);
            ThumbnailCheck.Reference signature = bitmap == null ? null : ThumbnailCheck.reference(bitmap);
            post(() -> {
                if (removed) return;
                reference = signature;
                if (signature != null) thumbnails.setVisibility(View.VISIBLE);
                if (bitmap != null) image.setImageBitmap(bitmap);
                else if (!item.video()) {
                    image.setScaleType(ImageView.ScaleType.CENTER);
                    image.setImageDrawable(icon(R.drawable.gallery, MUTED));
                }
                click(preview, () -> {
                    viewer = new Viewer(this);
                    if (item.video()) viewer.video(item, null);
                    else if (bitmap != null) viewer.image(bitmap);
                    else toast("Preview unavailable");
                });
            });
            Metadata info = Metadata.read(library, item);
            post(() -> {
                for (var pair : info.fields.entrySet()) field(details, pair.getKey(), pair.getValue());
                if (info.original) field(details, "Access", "Original requested");
                gap(details, 12);
            });
        });
    }

    private boolean saving;
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 14 && item != null) {
            find(removed ? pendingHash : null, removed);
            return;
        }
        if (code != LOCATION || item == null) return;
        if (library.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) render();
        if (saving) {
            saving = false;
            if (library.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) save();
            else note("Original kept", "Android may redact metadata without this permission. "
                    + "To preserve the original, no vault transfer was started.");
        }
    }

    private void save() {
        if (item.media() && !library.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            confirm("Preserve original metadata?", "Android may hide location metadata. "
                    + "Allow access to original media before encrypting this library file.", "Request access", () -> {
                saving = true;
                requestPermissions(new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION}, LOCATION);
            });
            return;
        }
        confirm("Save encrypted copy?", (item.media() ? "Android will be asked for original bytes. "
                : "Only the version this provider shares can be preserved. It may differ from the original. ")
                + "The public file stays in place until separately removed.\n\n" + Vault.WARNING,
                "Encrypt", () -> unlock(() -> task("Encrypting and verifying…", false, stop -> {
                    try (InputStream source = library.open(Metadata.source(library, item))) {
                        return new Vault(this).store(item.name, item.mime, item.size, source);
                    }
                }, digest -> {
                    String message = "The saved bytes passed a SHA-256 check. The public file is still visible. "
                            + "Check the vault copy before deleting anything irreplaceable.";
                    if (item.media()) confirm("Encrypted copy verified", message, "Review removal",
                            () -> removal(Base64.getEncoder().encodeToString(digest)));
                    else note("Encrypted copy verified", message);
                })));
    }

    private void compress() {
        LinearLayout box = column();
        pad(box, 22, 14);
        box.addView(label("JPEG · up to 2560 px. Loses original metadata, transparency, animation and motion. "
                + "The original stays untouched.", 15, MUTED));
        gap(box, 14);
        TextView quality = label("Quality 80%", 16, TEXT);
        box.addView(quality);
        SeekBar slider = new SeekBar(this);
        slider.setMin(30);
        slider.setMax(96);
        slider.setProgress(80);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int value, boolean user) { quality.setText(getString(R.string.quality, value)); }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        box.addView(slider);
        show(dialog("Compress a copy").setView(box).setNegativeButton("Cancel", null)
                .setPositiveButton("Preview size", (d, i) -> task("Encoding JPEG…", true,
                        stop -> Exports.compress(library, item, slider.getProgress()), this::saveJpeg)));
    }

    private void saveJpeg(byte[] bytes) {
        String name = Exports.jpegName(item.name);
        show(dialog(size(item.size) + " → " + size(bytes.length))
                .setMessage("Save the new JPEG publicly in Pictures/Image Cleaner or encrypt it in the vault? "
                        + "Both keep the original.\n\n" + Vault.WARNING)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Vault", (d,i) -> unlock(() -> task("Encrypting…", false,
                        stop -> new Vault(this).store(name, "image/jpeg", bytes.length,
                                new ByteArrayInputStream(bytes)),
                        result -> note("Verified", "Encrypted JPEG saved. Original kept."))))
                .setPositiveButton("Public", (d,i) -> task("Saving…", false, stop ->
                        Exports.publish(library, name, "image/jpeg", new ByteArrayInputStream(bytes),
                                Copies.digest().digest(bytes)), this::inspect)));
    }

    private void removal(String expected) {
        AlertDialog.Builder options = dialog("Remove this file?")
                .setMessage(item.name + "\n" + item.location() + "\n\n" + LIMITS + "\n\n"
                        + (item.media() ? "Delete bypasses the media trash. Trash may allow recovery."
                        : "Your provider controls retention and may also delete the remote original."))
                .setNegativeButton("Cancel", null)
                .setPositiveButton(item.media() ? "Delete now" : "Delete", (d,i) -> prepare(false, expected));
        if (item.media()) options.setNeutralButton("Trash", (d,i) -> prepare(true, expected));
        AlertDialog alert = show(options);
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(RED);
    }

    private void prepare(boolean trash, String expected) {
        task("Checking file before removal…", true, stop -> {
            if (expected != null) {
                String now = Copies.hash(library.open(Metadata.source(library, item)), stop);
                if (!expected.equals(now)) throw new UserError("File differs from the encrypted copy. Original kept.");
            }
            return Copies.hash(library.open(item.uri), stop);
        }, hash -> {
            pendingHash = hash;
            if (item.media()) {
                try {
                    PendingIntent intent = trash ? MediaStore.createTrashRequest(library.resolver, List.of(item.uri), true)
                            : MediaStore.createDeleteRequest(library.resolver, List.of(item.uri));
                    startIntentSenderForResult(intent.getIntentSender(), trash ? TRASH : DELETE, null, 0, 0, 0);
                } catch (Exception e) {
                    note("Request unavailable", "Android could not request removal. Try the source app.");
                }
            } else if (item.canDeleteDocument) {
                task("Requesting deletion…", false, stop -> DocumentsContract.deleteDocument(
                        library.resolver, item.uri), ok -> {
                    if (ok) report(false);
                    else note("Not confirmed", "The provider did not confirm removal.");
                });
            }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != DELETE && request != TRASH) return;
        if (result != RESULT_OK) { toast("Removal not confirmed"); return; }
        if (item == null) {
            note("Request accepted", "Android accepted the request. Recheck your library.\n\n" + LIMITS);
            return;
        }
        report(request == TRASH);
    }

    private void report(boolean trash) {
        removed = true;
        trashed = trash;
        body.removeAllViews();
        body.addView(label(trash ? "Trash request accepted" : "Deletion accepted", 25, TEXT));
        gap(body, 12);
        TextView status = label("Rechecking the source…", 16, MINT);
        body.addView(status);
        worker.execute(() -> {
            String check = library.check(item.uri);
            post(() -> status.setText(check));
        });
        gap(body, 12);
        body.addView(label(trash ? "The trashed item may still be recoverable." : LIMITS, 16, MUTED));
        gap(body, 16);
        if (pendingHash != null) body.addView(button("Check remaining files", R.drawable.copies, true,
                () -> find(pendingHash, true)));
        if (reference != null) {
            gap(body, 10);
            body.addView(button("Check for thumbnails", R.drawable.scan, false, this::thumbnails));
        }
        section(body, "CHECK SEPARATELY");
        body.addView(label(REVIEW, 16, TEXT));
        gap(body, 20);
        body.addView(button("Done", 0, false, this::finish));
    }

    private void find(String known, boolean afterRemoval) {
        task("Checking accessible files…", true, stop -> {
            String sha = known != null ? known : Copies.hash(library.open(item.uri), stop);
            Library.Index index = library.scan(stop);
            Copies.Result result = Copies.find(index.items, p -> library.open(p.uri), item,
                    sha, stop, i -> {
                        if (i % 32 == 0) progress("Checking " + i + " of " + index.items.size());
                    });
            result.unreadable += index.skipped;
            return result;
        }, result -> {
            List<MediaItem> matches = result.groups.isEmpty() ? List.of() : result.groups.get(0);
            LinearLayout box = column();
            pad(box, 20, 12);
            box.addView(label(library.coverage() + " · " + result.compared + " candidates compared · "
                    + result.unreadable + " unreadable files or folders", 14, MUTED));
            gap(box, 12);
            box.addView(label("Equal bytes can also mean two links to one file. "
                    + "Edited, resized, redacted or inaccessible versions may not match.", 15, TEXT));
            if (afterRemoval) box.addView(label(LIMITS, 14, MUTED));
            ScrollView list = new ScrollView(this);
            list.addView(box);
            AlertDialog.Builder builder = dialog(matches.size() + " exact matches")
                    .setView(list).setPositiveButton("Done", null);
            if (!library.fullAccess()) builder.setNeutralButton("Expand access", (dialog, which) ->
                    requestPermissions(Library.permissions(), 14));
            AlertDialog d = show(builder);
            links(box, matches, d);
            if (!result.leads.isEmpty()) {
                section(box, "SAME NAME · UNVERIFIED");
                links(box, result.leads, d);
            }
        });
    }

    private void thumbnails() {
        confirm("Check for possible thumbnails?", "Compare the preview with accessible images up to 512 KiB "
                + "and files marked thumb. Linked providers may download data. Private caches are outside "
                + "this search. A visual resemblance can be wrong. Nothing is deleted.", "Compare", () ->
                task("Looking for small previews…", true, stop -> ThumbnailCheck.scan(library, item,
                        reference, stop, n -> { if (n % 16 == 0) progress(n + " previews checked"); }),
                        result -> {
                            LinearLayout box = column();
                            pad(box, 20, 10);
                            box.addView(label(result.checked + " images checked · " + result.failed
                                    + " unreadable files or folders. Review each suggestion individually. "
                                    + "Similar colours and patterns can give false matches. Crops, other video "
                                    + "frames and private thumbnails may be missed.", 15, MUTED));
                            ScrollView list = new ScrollView(this);
                            list.addView(box);
                            AlertDialog d = show(dialog(result.possible.size() + " possible previews")
                                    .setView(list).setPositiveButton("Done", null));
                            links(box, result.possible, d);
                        }));
    }

    private void links(LinearLayout box, List<MediaItem> items, AlertDialog dialog) {
        for (MediaItem p : items) {
            gap(box, 8);
            box.addView(button(p.name + "\n" + p.location(), 0, false, () -> {
                dialog.dismiss();
                inspect(p);
            }));
        }
    }

    @Override protected void onStop() {
        if (viewer != null) viewer.close();
        viewer = null;
        super.onStop();
    }
}
