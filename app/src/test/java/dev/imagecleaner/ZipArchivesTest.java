package dev.imagecleaner;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import net.lingala.zip4j.ZipFile;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

import static android.provider.MediaStore.MediaColumns.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ZipArchivesTest {
    @Test public void encryptAndRestoreSelectedPhotoAndVideoWithoutRemovingOriginals() throws Exception {
        ArchiveProvider provider = Robolectric.setupContentProvider(ArchiveProvider.class, MediaStore.AUTHORITY);
        var types = Shadows.shadowOf(android.webkit.MimeTypeMap.getSingleton());
        types.addExtensionMimeTypeMapping("jpg", "image/jpeg");
        types.addExtensionMimeTypeMapping("mp4", "video/mp4");
        Library library = new Library(RuntimeEnvironment.getApplication());
        byte[] photoBytes = {1, 2, 3};
        byte[] videoBytes = {4, 5, 6, 7};
        MediaItem photo = provider.source("photo.jpg", "image/jpeg", photoBytes, "images");
        MediaItem video = provider.source("clip.mp4", "video/mp4", videoBytes, "video");
        char[] password = "testing-passphrase".toCharArray();
        ZipArchives.Saved saved = ZipArchives.export(library, List.of(photo, video), password);
        assertEquals(saved.name(), provider.rows.get(saved.uri()).getAsString(DISPLAY_NAME));
        assertEquals(0, (int) provider.rows.get(saved.uri()).getAsInteger(IS_PENDING));
        assertArrayEquals(photoBytes, provider.bytes(photo.uri));
        assertArrayEquals(videoBytes, provider.bytes(video.uri));
        try (ZipFile zip = new ZipFile(provider.files.get(saved.uri()), password)) {
            assertEquals(2, zip.getFileHeaders().size());
            assertTrue(zip.getFileHeaders().stream().allMatch(e -> e.isEncrypted()));
        }

        int before = provider.files.size();
        assertThrows(IOException.class,
                () -> ZipArchives.restore(library, saved.uri(), "wrong password".toCharArray()));
        assertEquals(before, provider.files.size());

        List<Uri> restored = ZipArchives.restore(library, saved.uri(), password);
        assertEquals(2, restored.size());
        assertArrayEquals(photoBytes, provider.bytes(restored.get(0)));
        assertArrayEquals(videoBytes, provider.bytes(restored.get(1)));
        assertEquals("Pictures/Image Cleaner/", provider.rows.get(restored.get(0)).getAsString(RELATIVE_PATH));
        assertEquals("Movies/Image Cleaner/", provider.rows.get(restored.get(1)).getAsString(RELATIVE_PATH));
        assertEquals(0, (int) provider.rows.get(restored.get(0)).getAsInteger(IS_PENDING));
        assertEquals(0, (int) provider.rows.get(restored.get(1)).getAsInteger(IS_PENDING));
        assertTrue(provider.files.get(saved.uri()).isFile());
    }

    public static final class ArchiveProvider extends ContentProvider {
        final Map<Uri, File> files = new LinkedHashMap<>();
        final Map<Uri, ContentValues> rows = new LinkedHashMap<>();
        private int next = 10;
        @Override public boolean onCreate() { return true; }

        MediaItem source(String name, String mime, byte[] data, String type) throws IOException {
            Uri uri = Uri.parse("content://media/external_primary/" + type + "/media/1");
            File file = File.createTempFile("source-", ".bin", getContext().getCacheDir());
            Files.write(file.toPath(), data);
            files.put(uri, file);
            return new MediaItem(uri, name, mime, "external_primary", "Source/", data.length, 0, null, false);
        }

        byte[] bytes(Uri uri) throws IOException { return Files.readAllBytes(files.get(uri).toPath()); }

        @Override public Uri insert(Uri uri, ContentValues values) {
            Uri target = ContentUris.withAppendedId(uri, next++);
            try {
                files.put(target, File.createTempFile("output-", ".bin", getContext().getCacheDir()));
            } catch (IOException e) { throw new UncheckedIOException(e); }
            rows.put(target, new ContentValues(values));
            return target;
        }

        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            File file = files.get(uri);
            if (file == null) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(file, mode.startsWith("w")
                    ? ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE
                    : ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
            if (!rows.containsKey(uri)) return 0;
            rows.get(uri).putAll(values);
            return 1;
        }

        @Override public int delete(Uri uri, String where, String[] args) {
            if (!rows.containsKey(uri)) throw new AssertionError("Must not delete input");
            rows.remove(uri);
            return files.remove(uri).delete() ? 1 : 0;
        }

        @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String sort) {
            MatrixCursor cursor = new MatrixCursor(new String[]{DISPLAY_NAME});
            if (rows.containsKey(uri)) cursor.addRow(new Object[]{rows.get(uri).getAsString(DISPLAY_NAME)});
            return cursor;
        }

        @Override public String getType(Uri uri) { return null; }
    }
}
