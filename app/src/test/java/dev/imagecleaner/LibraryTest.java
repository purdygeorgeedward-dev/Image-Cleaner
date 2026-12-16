package dev.imagecleaner;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.util.*;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;


import static org.junit.Assert.*;
import static android.provider.MediaStore.MediaColumns.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LibraryTest {
    private MediaItem item(String name, long size) {
        return new MediaItem(Uri.parse("content://example/" + name), name, "image/jpeg",
                null, null, size, -1, null, false);
    }

    @Test public void pickerIsNotADeletableMediaUri() {
        assertFalse(MediaItem.isMedia(Uri.parse("content://media/picker/0/authority/media/12")));
        assertFalse(MediaItem.isMedia(Uri.parse("content://other/external/images/media/12")));
        assertFalse(MediaItem.isMedia(Uri.parse("content://media/external/images/media")));
        assertTrue(MediaItem.isMedia(Uri.parse("content://media/external_primary/video/media/12")));
        assertTrue(MediaItem.isMedia(Uri.parse("content://media/external/images/media/12")));
    }

    @Test public void copiesCompareBytesAndSkipUnreadableSources() {
        MediaItem a = item("a.jpeg", 4);
        MediaItem b = item("different.jpg", 4);
        MediaItem c = item("a.png", 4);
        MediaItem d = item("offline.png", 4);
        MediaItem e = item("other.png", 128);
        Copies.Reader reader = p -> {
            if (p == d) throw new IOException();
            if (p == e) fail("Should skip unique size");
            return new ByteArrayInputStream((p == c ? "1235" : "1234").getBytes());
        };
        List<MediaItem> items = List.of(a,b,c,d,e);
        CancellationSignal stop = new CancellationSignal();
        Copies.Result result = Copies.find(items, reader, null, null, stop, i -> {});
        assertEquals(List.of(List.of(a,b)), result.groups);
        assertEquals(1, result.unreadable);
        assertEquals(3, result.compared);
        Copies.Result filtered = Copies.find(items, reader, a,
                "A6xnQhbz4Vx2HuGl4lXwZ5U2I8iziLRFnhP5eNfIRvQ=", stop, i -> {});
        assertEquals(List.of(c), filtered.leads);
        assertEquals(List.of(List.of(b)), filtered.groups);
        stop.cancel();
        assertThrows(OperationCanceledException.class,
                () -> Copies.find(items, reader, null, null, stop, i -> {}));
    }

    @Test public void providerWithoutSizeCanStillMatch() {
        MediaItem one = item("img.jpg", -1), two = item("download.jpg", 3);
        Copies.Result result = Copies.find(List.of(one,two), p -> new ByteArrayInputStream(new byte[3]),
                null, null, new CancellationSignal(), i -> {});
        assertEquals(List.of(List.of(one, two)), result.groups);
    }

    public static final class MediaProvider extends ContentProvider {
        File source;
        ClipData requested;
        String method;
        boolean deny;

        @Override public Bundle call(String name, String arg, Bundle extras) {
            if (!name.equals("create_delete_request") && !name.equals("create_trash_request"))
                return super.call(name, arg, extras);
            requested = extras.getParcelable("clip_data");
            method = name;
            if (deny) throw new SecurityException("No grant");
            Bundle response = new Bundle();
            response.putParcelable("result", android.app.PendingIntent.getActivity(getContext(), 0,
                    new Intent("dev.imagecleaner.TEST_REQUEST"), android.app.PendingIntent.FLAG_IMMUTABLE));
            return response;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            if (source == null) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String order) {
            boolean movie = uri.getPath().contains("video");
            MatrixCursor c = new MatrixCursor(new String[]{_ID, DISPLAY_NAME, MIME_TYPE, SIZE,
                    DATE_MODIFIED, VOLUME_NAME, RELATIVE_PATH, OWNER_PACKAGE_NAME});
            c.addRow(new Object[]{movie ? 2 : 1, movie ? "film.mp4" : "photo.jpg",
                    movie ? "video/mp4" : "image/jpeg", 128, 12345678,
                    "external_primary", movie ? "Movies/" : "DCIM/Camera/", "dev.test"});
            return c;
        }
        @Override public int delete(Uri u, String s, String[] a) { throw new AssertionError(); }
        @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new AssertionError(); }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { throw new AssertionError(); }
    }

    @Test public void sharedVolumesAndFoldersArePreserved() throws Exception {
        Robolectric.setupContentProvider(MediaProvider.class, MediaStore.AUTHORITY);
        Library lib = new Library(RuntimeEnvironment.getApplication());
        Library.Index index = lib.scan(new CancellationSignal());
        assertEquals(0, index.skipped);
        assertEquals(2, index.items.size());
        MediaItem image = index.items.get(0);
        assertTrue(image.matches("camera"));
        assertTrue(image.matches("DEV.TEST"));
        assertEquals("Internal shared storage / DCIM/Camera/", image.location());
        assertEquals("Camera", image.folderName());
        assertEquals("photo.jpg", lib.inspect(image.uri).name);
        assertEquals(12345678000L, image.modified);
        MediaItem video = index.items.get(1);
        assertTrue(video.video());
        assertEquals("content://media/external_primary/video/media/2", video.uri.toString());
    }
}
