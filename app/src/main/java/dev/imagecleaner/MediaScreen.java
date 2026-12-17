package dev.imagecleaner;

import android.Manifest;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import java.io.*;
import java.util.*;

/** Shared gallery and inspector actions. Each confirmation operates on a fixed snapshot. */
abstract class MediaScreen extends Screen {
    private static final int MEDIA_RESULT = 80, ORIGINAL_ACCESS = 81;
    private List<MediaItem> waitingForAccess;
    private Request pending;

    record Request(List<MediaItem> items, boolean hide, boolean trash, String fingerprint) {
        List<Uri> media() {
            List<Uri> uris = new ArrayList<>();
            for (MediaItem p : items) if (p.media()) uris.add(p.uri);
            return uris;
        }
        List<MediaItem> documents() {
            List<MediaItem> docs = new ArrayList<>();
            for (MediaItem p : items) if (!p.media() && p.canDeleteDocument) docs.add(p);
            return docs;
        }
    }

    abstract void onFilesChanged();

    void readOnly(MediaItem item) {
        confirm("Read-only file", "The provider doesn’t allow removal here. Open file info to find a "
                + "matching library file, or delete it in the source app.", "Info", () -> inspect(item));
    }

    final void review(List<MediaItem> selection, boolean hide) {
        if (selection.isEmpty() || pending != null || current != null) return;
        List<MediaItem> editable = new ArrayList<>();
        for (MediaItem p : selection) if (p.media() || p.canDeleteDocument) editable.add(p);
        if (editable.size() != selection.size()) {
            if (selection.size() == 1) {
                readOnly(selection.get(0));
                return;
            }
            String message = (selection.size() - editable.size()) + " read-only files will stay in place. "
                    + "Remove them through the source app.";
            if (editable.isEmpty()) note("Read-only files", message);
            else confirm("Some files are read-only", message, "Review " + editable.size() + " editable",
                    () -> review(editable, hide));
            return;
        }
        List<MediaItem> files = List.copyOf(editable);
        boolean documents = files.stream().anyMatch(p -> !p.media());
        String count = files.size() == 1 ? "this file" : files.size() + " files";
        StringBuilder message = new StringBuilder();
        if (hide) {
            message.append("Encrypt in the vault, verify, then remove the public originals. ")
                    .append("If removal is canceled, the originals stay visible.\n\n")
                    .append(Vault.WARNING).append("\n\n");
        } else if (!documents) {
            message.append("Delete now permanently removes the selected local files without moving them to Trash. ")
                    .append("Choose Trash if you might want to recover them.\n\n");
        }
        if (documents) message.append("Your provider may remove a cloud original and sync the deletion. ")
                .append("It may supply a different version of a file.\n\n");
        message.append(LIMITS);
        for (MediaItem p : files) message.append("\n\n").append(p.name).append("\n").append(p.location());
        AlertDialog.Builder builder = dialog((hide ? "Hide " : "Delete ") + count + "?")
                .setMessage(message).setNegativeButton("Cancel", null)
                .setPositiveButton(hide ? "Hide" : "Delete now", (d, i) -> {
                    if (hide) beginHide(files);
                    else beginDelete(files, false);
                });
        if (!hide && !documents)
            builder.setNeutralButton("Trash", (d, i) -> beginDelete(files, true));
        AlertDialog prompt = show(builder);
        if (!hide) prompt.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(RED);
    }

    private void beginHide(List<MediaItem> files) {
        if (files.stream().anyMatch(MediaItem::media) && !library.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            confirm("Preserve original metadata?", "Android may redact location details. Allow original "
                    + "media access to preserve those bytes when hiding your files.", "Request access", () -> {
                waitingForAccess = files;
                requestPermissions(new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION}, ORIGINAL_ACCESS);
            });
            return;
        }
        unlock(() -> task("Encrypting and verifying…", true, stop -> {
            Vault vault = new Vault(this);
            List<String> digests = new ArrayList<>();
            for (MediaItem p : files) {
                stop.throwIfCanceled();
                progress("Encrypting " + (digests.size() + 1) + " of " + files.size());
                try (InputStream in = library.open(Metadata.source(library, p))) {
                    byte[] digest = vault.store(p.name, p.mime, p.size, in);
                    digests.add(Base64.getEncoder().encodeToString(digest));
                } catch (Exception e) {
                    throw new UserError("Couldn’t verify every file. All public originals were kept. "
                            + "Check the vault for any copies already saved.");
                }
            }
            progress("Checking originals…");
            for (int i = 0; i < files.size(); i++) {
                stop.throwIfCanceled();
                String now = Copies.hash(library.open(Metadata.source(library, files.get(i))), stop);
                if (!digests.get(i).equals(now))
                    throw new UserError("A file changed. Vault copies saved. All public originals were kept.");
            }
            return new Request(files, true, false, digests.size() == 1 ? digests.get(0) : null);
        }, this::requestRemoval));
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code != ORIGINAL_ACCESS) return;
        List<MediaItem> files = waitingForAccess;
        waitingForAccess = null;
        if (files != null && library.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) beginHide(files);
        else note("Originals kept", "Couldn’t obtain original media access. No files were hidden.");
    }

    // The inspector can retain a digest for its post-deletion copy search.
    boolean checkCopies() { return false; }

    private void beginDelete(List<MediaItem> files, boolean trash) {
        if (checkCopies() && files.size() == 1) {
            task("Checking file…", true, stop -> {
                String digest;
                try { digest = Copies.hash(library.open(files.get(0).uri), stop); }
                catch (IOException | SecurityException unreadable) { digest = null; }
                return new Request(files, false, trash, digest);
            }, this::requestRemoval);
        } else requestRemoval(new Request(files, false, trash, null));
    }

    private void requestRemoval(Request request) {
        List<Uri> uris = request.media();
        if (uris.isEmpty()) {
            removeDocuments(request);
            return;
        }
        try {
            PendingIntent intent = request.trash
                    ? MediaStore.createTrashRequest(library.resolver, uris, true)
                    : MediaStore.createDeleteRequest(library.resolver, uris);
            pending = request;
            startIntentSenderForResult(intent.getIntentSender(), MEDIA_RESULT, null, 0, 0, 0);
        } catch (Exception e) {
            pending = null;
            note("Removal unavailable", (request.hide ? "Vault copies saved. Public files are still visible. " : "")
                    + "Android could not request removal. Check access or try the source app.");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != MEDIA_RESULT) return;
        Request request = pending;
        pending = null;
        if (request == null) {
            onFilesChanged();
            note("Check the library", "The request was interrupted. Recheck the files before trying again.");
        } else if (result != RESULT_OK) {
            if (request.hide) note("Public files still visible", "Vault copies saved. Removal was not confirmed.");
            else toast("Removal canceled");
        } else removeDocuments(request);
    }

    private void removeDocuments(Request request) {
        List<MediaItem> documents = request.documents();
        if (documents.isEmpty()) {
            completed(request, 0);
            return;
        }
        // Never start document deletion after a rejected Android media request.
        task("Contacting document providers…", false, stop -> {
            int failed = 0;
            for (MediaItem p : documents) {
                stop.throwIfCanceled();
                try {
                    if (!DocumentsContract.deleteDocument(library.resolver, p.uri)) failed++;
                } catch (IOException | RuntimeException e) { failed++; }
            }
            return failed;
        }, failed -> completed(request, failed));
    }

    void completed(Request request, int failed) {
        onFilesChanged();
        if (failed > 0) {
            note("Check the library", (request.hide ? "Vault copies saved. " : "")
                    + "Removal was not confirmed for " + failed + " of " + request.items.size() + " files.");
        } else {
            String outcome = request.hide ? "Moved to vault" : request.trash ? "Moved to trash" : "Deletion accepted";
            toast(outcome + " · " + request.items.size());
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return pending; }
    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        if (getLastNonConfigurationInstance() instanceof Request request) pending = request;
    }
}
