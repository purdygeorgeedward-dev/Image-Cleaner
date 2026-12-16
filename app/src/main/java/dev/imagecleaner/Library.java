package dev.imagecleaner;

import static android.provider.MediaStore.MediaColumns.*;
import static android.provider.DocumentsContract.Document.*;
import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.*;

final class Library {
    private static final String[] MEDIA = {_ID, DISPLAY_NAME, MIME_TYPE, SIZE, DATE_MODIFIED,
            VOLUME_NAME, RELATIVE_PATH, OWNER_PACKAGE_NAME};
    private static final String[] DOCUMENT = {COLUMN_DOCUMENT_ID, COLUMN_DISPLAY_NAME,
            COLUMN_MIME_TYPE, COLUMN_SIZE, COLUMN_LAST_MODIFIED, COLUMN_FLAGS};
    private static final String STORAGE = "com.android.externalstorage.documents";
    final Context context;
    final ContentResolver resolver;

    Library(Context context) {
        this.context = context.getApplicationContext();
        resolver = context.getContentResolver();
    }

    static String[] permissions() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        if (Build.VERSION.SDK_INT == 33) return new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    boolean granted(String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    boolean fullAccess() {
        return Build.VERSION.SDK_INT < 33 ? granted(Manifest.permission.READ_EXTERNAL_STORAGE)
                : granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO);
    }

    String coverage() {
        if (Build.VERSION.SDK_INT < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE)
                ? "Shared media" : "Limited access";
        boolean photos = granted(Manifest.permission.READ_MEDIA_IMAGES);
        boolean videos = granted(Manifest.permission.READ_MEDIA_VIDEO);
        if (photos && videos) return "Shared media";
        if (photos) return "Photos allowed";
        if (videos) return "Videos allowed";
        if (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
            return "Selected media";
        return "Limited access";
    }

    List<UriPermission> trees() {
        List<UriPermission> result = new ArrayList<>();
        for (UriPermission p : resolver.getPersistedUriPermissions()) {
            if (p.isReadPermission() && DocumentsContract.isTreeUri(p.getUri())) result.add(p);
        }
        return result;
    }

    static final class Index {
        final List<MediaItem> items = new ArrayList<>();
        int skipped;
        String warning() {
            return skipped == 0 ? "" : " · " + skipped + " sources or folders unreadable";
        }
    }

    Index scan(CancellationSignal stop) {
        Index result = new Index();
        Map<String, MediaItem> found = new LinkedHashMap<>();
        readStore(false, found, result, stop);
        readStore(true, found, result, stop);
        for (UriPermission tree : trees()) readTree(tree.getUri(), found, result, stop);
        result.items.addAll(found.values());
        return result;
    }

    private void readStore(boolean video, Map<String, MediaItem> found, Index result, CancellationSignal stop) {
        Uri collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        try (Cursor c = resolver.query(collection,
                MEDIA, null, null, DATE_MODIFIED + " DESC", stop)) {
            if (c == null) throw new IOException();
            while (c.moveToNext()) {
                stop.throwIfCanceled();
                String volume = string(c, VOLUME_NAME);
                if (volume == null) volume = "external";
                Uri base = video ? MediaStore.Video.Media.getContentUri(volume)
                        : MediaStore.Images.Media.getContentUri(volume);
                MediaItem image = read(ContentUris.withAppendedId(base, number(c, _ID)), c, true, false);
                found.put(image.identity(), image);
            }
        } catch (Exception e) {
            stop.throwIfCanceled();
            result.skipped++;
        }
    }

    private void readTree(Uri tree, Map<String, MediaItem> found, Index result, CancellationSignal stop) {
        Queue<String> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        pending.add(DocumentsContract.getTreeDocumentId(tree));
        while (!pending.isEmpty()) {
            stop.throwIfCanceled();
            String parent = pending.remove();
            if (!visited.add(parent)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
            try (Cursor c = resolver.query(children, DOCUMENT, null, null, null, stop)) {
                if (c == null) throw new IOException();
                if (c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)) result.skipped++;
                while (c.moveToNext()) {
                    stop.throwIfCanceled();
                    String id = string(c, COLUMN_DOCUMENT_ID);
                    String type = string(c, COLUMN_MIME_TYPE);
                    if (MIME_TYPE_DIR.equals(type)) {
                        pending.add(id);
                    } else {
                        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                        MediaItem image = read(uri, c, false, true);
                        if (image.mime.startsWith("image/") || image.video()) found.putIfAbsent(image.identity(), image);
                    }
                }
            } catch (Exception e) {
                stop.throwIfCanceled();
                result.skipped++;
            }
        }
    }

    MediaItem inspect(Uri uri) throws IOException {
        boolean doc = DocumentsContract.isDocumentUri(context, uri);
        boolean media = MediaItem.isMedia(uri);
        // Picker and remote providers need not support MediaStore-specific projections.
        try (Cursor c = resolver.query(uri, media ? MEDIA : null, null, null, null)) {
            if (c != null && c.moveToFirst()) return read(uri, c, media, doc);
        } catch (RuntimeException e) {
            if (media) throw new IOException("This item is no longer accessible.", e);
        }
        if (media) throw new IOException("This item is no longer accessible.");
        return new MediaItem(uri, null, resolver.getType(uri), null, null, -1, -1, null, false);
    }

    private MediaItem read(Uri uri, Cursor c, boolean media, boolean doc) {
        String name = string(c, DISPLAY_NAME);
        String type = string(c, MIME_TYPE);
        if (type == null || type.equals("application/octet-stream")) {
            if (name != null) type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
            if (type == null) type = resolver.getType(uri);
        }
        String volume = media ? string(c, VOLUME_NAME) : null;
        String path = media ? string(c, RELATIVE_PATH) : null;
        long modified = doc ? number(c, COLUMN_LAST_MODIFIED) : number(c, DATE_MODIFIED);
        if (!doc && modified > 0) modified *= 1000;
        if (doc && STORAGE.equals(uri.getAuthority())) {
            String id = DocumentsContract.getDocumentId(uri);
            int split = id.indexOf(':');
            if (split > 0) {
                String disk = id.substring(0, split);
                volume = "primary".equals(disk) ? "external_primary" : disk.toLowerCase(Locale.ROOT);
                String relative = id.substring(split+1);
                path = relative.substring(0, relative.lastIndexOf('/') + 1);
            }
        }
        long flags = number(c, COLUMN_FLAGS);
        boolean deletable = doc && flags >= 0 && (flags & FLAG_SUPPORTS_DELETE) != 0
                && context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
        return new MediaItem(uri, name, type, volume, path, number(c, SIZE), modified,
                media ? string(c, OWNER_PACKAGE_NAME) : null, deletable);
    }

    static String string(Cursor c, String key) {
        int i = c.getColumnIndex(key);
        return i < 0 || c.isNull(i) ? null : c.getString(i);
    }

    static long number(Cursor c, String key) {
        int i = c.getColumnIndex(key);
        return i < 0 || c.isNull(i) ? -1 : c.getLong(i);
    }

    InputStream open(Uri uri) throws IOException {
        InputStream stream = resolver.openInputStream(uri);
        if (stream == null) throw new IOException("Provider did not return a file.");
        return stream;
    }

    // Resolve a mounted volume when Android exposes it. Never derive a disk path from picker IDs.
    String localPath(MediaItem item) {
        if (item.volume == null || item.folder == null) return null;
        try {
            var manager = context.getSystemService(android.os.storage.StorageManager.class);
            for (var disk : manager.getStorageVolumes()) {
                if (item.volume.equals(disk.getMediaStoreVolumeName()) && disk.getDirectory() != null) {
                    return new File(new File(disk.getDirectory(), item.folder), item.name).getAbsolutePath();
                }
            }
        } catch (RuntimeException ignored) {}
        return null;
    }

    // A missing row is not proof of erasure. Access may simply have expired.
    String check(Uri uri) {
        boolean media = MediaItem.isMedia(uri);
        android.os.Bundle args = new android.os.Bundle();
        if (media) args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
        try (Cursor c = media ? resolver.query(uri, new String[]{_ID, IS_TRASHED}, args, null)
                : resolver.query(uri, null, null, null, null)) {
            if (c == null) return "The provider could not verify the item.";
            if (!c.moveToFirst()) return "The item is no longer listed at this address.";
            if (media && number(c, IS_TRASHED) == 1) return "Android still lists the item in trash.";
            return "The item is still listed by its provider.";
        } catch (RuntimeException e) {
            return "Access ended. The item's status could not be verified.";
        }
    }
}
