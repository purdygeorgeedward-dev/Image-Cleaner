package dev.imagecleaner;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ScreenTest {
    private TextView find(View view, String text) {
        if (view instanceof TextView v && text.contentEquals(v.getText())) return v;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView v = find(group.getChildAt(i), text);
                if (v != null) return v;
            }
        }
        return null;
    }

    private void settle(Screen screen) throws Exception {
        for (int i = 0; i < 3; i++) {
            screen.worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idle();
        }
        shadowOf(Looper.getMainLooper()).idleFor(80, TimeUnit.MILLISECONDS);
    }

    private void snapshot(Screen activity, String file) throws Exception {
        View root = activity.root;
        assertTrue(root.getWidth() > 0);
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        File dir = new File("build/reports/screens");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, file + ".png"))) {
            assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, out));
        }
    }

    @Test public void disclaimerAndPicker() throws Exception {
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity screen = controller.get();
            AlertDialog warning = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(warning.isShowing());
            assertTrue(shadowOf(warning).getMessage().toString().contains(Screen.LIMITS));
            warning.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            settle(screen);
            assertNotNull(find(screen.root, "Allow media access"));
            snapshot(screen, "empty");
            find(screen.root, "Inspect").performClick();
            shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(0);
            Intent files = shadowOf(screen).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, files.getAction());
            assertArrayEquals(new String[]{"image/*", "video/*"}, files.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
        }
    }

    @Test public void inspectorIsSecureAndDeletionRequiresExplicitChoice() throws Exception {
        Robolectric.setupContentProvider(LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), InspectActivity.class)
                .setData(Uri.parse("content://media/external_primary/images/media/1"));
        try (var controller = Robolectric.buildActivity(InspectActivity.class, intent).setup()) {
            InspectActivity screen = controller.get();
            settle(screen);
            assertTrue((screen.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            assertNotNull(find(screen.root, "photo.jpg"));
            assertNotNull(find(screen.root, "Internal shared storage / DCIM/Camera/"));
            snapshot(screen, "inspector");
            find(screen.root, "Remove file…").performClick();
            AlertDialog warning = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(shadowOf(warning).getMessage().toString().contains(Screen.LIMITS));
            assertEquals("Trash", warning.getButton(DialogInterface.BUTTON_NEUTRAL).getText().toString());
            warning.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            settle(screen);
            assertNull(shadowOf(screen).getNextStartedActivity());
        }
    }

    @Test public void vaultStartsLocked() throws Exception {
        try (var controller = Robolectric.buildActivity(VaultActivity.class).setup()) {
            VaultActivity screen = controller.get();
            settle(screen);
            assertNotNull(find(screen.root, "Unlock with screen lock"));
            assertNull(find(screen.root, "Restore"));
            snapshot(screen, "vault");
        }
    }
    @Test public void compressedImageAndThumbnailSimilarity() throws Exception {
        LibraryTest.MediaProvider provider = Robolectric.setupContentProvider(LibraryTest.MediaProvider.class,
                MediaStore.AUTHORITY);
        Library library = new Library(RuntimeEnvironment.getApplication());
        provider.source = new File(library.context.getCacheDir(), "sample.png");
        Bitmap original = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(original);
        canvas.drawColor(Color.BLUE);
        Paint paint = new Paint();
        paint.setColor(Color.GREEN);
        canvas.drawRect(50, 50, 260, 355, paint);
        try (FileOutputStream out = new FileOutputStream(provider.source)) {
            original.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        MediaItem item = library.scan(new CancellationSignal()).items.get(0);
        byte[] jpeg = Exports.compress(library, item, 75);
        Bitmap copy = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        assertEquals(600, copy.getWidth());
        assertEquals(400, copy.getHeight());
        assertTrue(provider.source.isFile());
        var ref = ThumbnailCheck.reference(original);
        Bitmap small = Bitmap.createScaledBitmap(copy, 60, 40, true);
        assertTrue(ref.original().similar(ThumbnailCheck.reference(small).original()));
        small.eraseColor(Color.RED);
        assertFalse(ref.original().similar(ThumbnailCheck.reference(small).original()));
    }

    private MediaGrid grid(View view) {
        if (view instanceof MediaGrid g) return g;
        if (view instanceof ViewGroup group) {
            for (int i=0; i < group.getChildCount(); i++) {
                MediaGrid g = grid(group.getChildAt(i));
                if (g != null) return g;
            }
        }
        return null;
    }

    @Test public void galleryAcceptsPinchAndFolderNavigation() throws Exception {
        Robolectric.setupContentProvider(LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity screen = controller.get();
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            settle(screen);
            MediaGrid grid = grid(screen.root);
            assertEquals(2, grid.getAdapter().getItemCount());
            var layout = (androidx.recyclerview.widget.GridLayoutManager) grid.getLayoutManager();
            assertEquals(3, layout.getSpanCount());
            long now = SystemClock.uptimeMillis();
            MotionEvent.PointerProperties[] pointers = new MotionEvent.PointerProperties[2];
            MotionEvent.PointerCoords[] points = new MotionEvent.PointerCoords[2];
            for (int i=0; i<2; i++) {
                pointers[i] = new MotionEvent.PointerProperties();
                pointers[i].id = i;
                pointers[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                points[i] = new MotionEvent.PointerCoords();
                points[i].y = 140;
            }
            int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN | 256,
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE,
                    MotionEvent.ACTION_POINTER_UP | 256, MotionEvent.ACTION_UP};
            for (int i = 0; i < actions.length; i++) {
                points[0].x = 250 - 40 * i;
                points[1].x = 420 + 40 * i;
                MotionEvent event = MotionEvent.obtain(now, now + 17L*i, actions[i],
                        i == 0 || i == 6 ? 1 : 2, pointers, points, 0, 0, 1, 1,
                        0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
                grid.dispatchTouchEvent(event);
                event.recycle();
            }
            settle(screen);
            assertTrue(layout.getSpanCount() < 3);
            ((View)find(screen.root, "Folders").getParent()).performClick();
            settle(screen);
            assertEquals(2, layout.getSpanCount());
            assertNotNull(find(screen.root, "Camera"));
            assertNotNull(find(screen.root, "Movies"));
        }
    }

    @Test @Config(sdk=30) public void android11PermissionAndStartup() throws Exception {
        assertArrayEquals(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, Library.permissions());
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity screen = controller.get();
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            settle(screen);
            assertNotNull(find(screen.root, "Inspect"));
        }
    }
}
