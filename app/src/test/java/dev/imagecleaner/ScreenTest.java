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
            find(screen.root, "DELETE").performClick();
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

    private MainActivity openGallery(org.robolectric.android.controller.ActivityController<MainActivity> c)
            throws Exception {
        MainActivity screen = c.setup().get();
        ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        settle(screen);
        return screen;
    }

    @Test public void selectThenDeleteOnlyCheckedFilesAndHandleRefusal() throws Exception {
        LibraryTest.MediaProvider provider = Robolectric.setupContentProvider(
                LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity screen = openGallery(controller);
            MediaGrid grid = grid(screen.root);
            assertTrue(find(screen.root, "DELETE").isShown());
            assertTrue(find(screen.root, "HIDE").isShown());
            find(screen.root, "DELETE").performClick();
            assertNull(provider.requested);
            assertTrue(grid.selection().isEmpty());

            grid.getChildAt(0).performClick();
            grid.getChildAt(1).performClick();
            settle(screen);
            assertNull(shadowOf(screen).getNextStartedActivity());
            assertTrue(grid.getChildAt(0).isSelected());
            assertTrue(grid.getChildAt(1).isSelected());
            assertEquals(2, grid.selection().size());
            assertTrue(grid.getChildAt(0).performLongClick());
            Intent info = shadowOf(screen).getNextStartedActivity();
            assertEquals(InspectActivity.class.getName(), info.getComponent().getClassName());
            assertEquals(grid.selection().get(0).uri, info.getData());
            assertEquals(2, grid.selection().size());
            snapshot(screen, "selected");
            find(screen.root, "DELETE (2)").performClick();
            AlertDialog prompt = ShadowAlertDialog.getLatestAlertDialog();
            String message = shadowOf(prompt).getMessage().toString();
            assertTrue(message.contains("photo.jpg"));
            assertTrue(message.contains("film.mp4"));
            assertTrue(message.contains(Screen.LIMITS));
            assertTrue(message.contains("permanently removes the selected local files without moving them to Trash"));
            assertNull(provider.requested);
            prompt.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            settle(screen);
            assertNull(provider.requested);
            assertEquals(2, grid.selection().size());

            grid.getChildAt(0).performClick();
            assertFalse(grid.getChildAt(0).isSelected());
            assertEquals("film.mp4", grid.selection().get(0).name);
            provider.deny = true;
            find(screen.root, "DELETE (1)").performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            settle(screen);
            assertEquals("create_delete_request", provider.method);
            assertEquals(1, provider.requested.getItemCount());
            assertEquals(grid.selection().get(0).uri, provider.requested.getItemAt(0).getUri());
            assertTrue(shadowOf(ShadowAlertDialog.getLatestAlertDialog()).getMessage().toString()
                    .contains("could not request removal"));
            assertEquals(1, grid.selection().size());
        }
    }

    @Test public void multiSelectUsesAndroidConsentAndResetsAfterApproval() throws Exception {
        LibraryTest.MediaProvider provider = Robolectric.setupContentProvider(
                LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity screen = openGallery(controller);
            MediaGrid grid = grid(screen.root);
            grid.getChildAt(0).performClick();
            grid.getChildAt(1).performClick();
            find(screen.root, "DELETE (2)").performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            settle(screen);
            assertEquals("create_delete_request", provider.method);
            assertEquals(2, provider.requested.getItemCount());
            for (int i = 0; i < 2; i++)
                assertEquals(grid.selection().get(i).uri, provider.requested.getItemAt(i).getUri());
            screen.onActivityResult(80, Activity.RESULT_CANCELED, null);
            assertEquals(2, grid.selection().size());
            find(screen.root, "DELETE (2)").performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
            settle(screen);
            assertEquals("create_trash_request", provider.method);
            screen.onActivityResult(80, Activity.RESULT_OK, null);
            settle(screen);
            assertTrue(grid.selection().isEmpty());
            assertTrue(find(screen.root, "DELETE").isShown());
        }
    }

    @Test public void cancelHideAndChangeTabsClearsSelection() throws Exception {
        LibraryTest.MediaProvider provider = Robolectric.setupContentProvider(
                LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity screen = openGallery(controller);
            MediaGrid grid = grid(screen.root);
            grid.getChildAt(0).performClick();
            assertNotNull(find(screen.root, "Info"));
            find(screen.root, "HIDE").performClick();
            shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(1);
            AlertDialog hide = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(shadowOf(hide).getMessage().toString().contains("photo.jpg"));
            assertFalse(shadowOf(hide).getMessage().toString().contains("film.mp4"));
            hide.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            settle(screen);
            assertNull(provider.requested);
            ((View)find(screen.root, "Folders").getParent()).performClick();
            settle(screen);
            assertTrue(grid.selection().isEmpty());
            assertFalse(find(screen.root, "DELETE").isShown());
            grid.getChildAt(0).performClick();
            settle(screen);
            assertTrue(find(screen.root, "DELETE").isShown());
            assertTrue(grid.selection().isEmpty());
        }
    }

    @Test public void zipRouteOffersArchivesWithoutStartingRemoval() throws Exception {
        LibraryTest.MediaProvider provider = Robolectric.setupContentProvider(
                LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        try (var controller = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity screen = openGallery(controller);
            MediaGrid grid = grid(screen.root);
            grid.getChildAt(0).performClick();
            grid.getChildAt(1).performClick();
            find(screen.root, "HIDE").performClick();
            shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(0);
            AlertDialog zip = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(shadowOf(zip).getMessage().toString().contains("2 selected items"));
            assertTrue(shadowOf(zip).getMessage().toString().contains("Originals stay in place"));
            assertNull(provider.requested);
            zip.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            grid.clearSelection();
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(screen, "sources");
            shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(6);
            Intent intent = shadowOf(screen).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.getAction());
            assertTrue(java.util.Arrays.asList(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
                    .contains("application/zip"));
            assertNull(provider.requested);
        }
    }

    @Test public void readOnlyInspectorOffersMatchesInsteadOfDeletion() throws Exception {
        LibraryTest.MediaProvider provider = Robolectric.setupContentProvider(
                LibraryTest.MediaProvider.class, MediaStore.AUTHORITY);
        Intent i = new Intent(RuntimeEnvironment.getApplication(), InspectActivity.class)
                .setData(Uri.parse("content://media/picker/0/authority/media/12"));
        try (var controller = Robolectric.buildActivity(InspectActivity.class, i).setup()) {
            InspectActivity screen = controller.get();
            settle(screen);
            find(screen.root, "DELETE").performClick();
            AlertDialog readOnly = ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("Find matches", readOnly.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString());
            assertNull(provider.requested);
        }
    }

    @Test public void selectVaultFilesBeforeUnhideOrDelete() throws Exception {
        try (var controller = Robolectric.buildActivity(VaultActivity.class).setup()) {
            VaultActivity screen = controller.get();
            // Synthetic entries exercise the unlocked layout without using the device Keystore.
            org.robolectric.util.ReflectionHelpers.setField(screen, "unlocked", true);
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(screen, "render",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(java.util.List.class,
                            java.util.List.of(new Vault.Entry("a", "sky.jpg", "image/jpeg", 128),
                                    new Vault.Entry("b", "river.mp4", "video/mp4", 256))));
            ((View)find(screen.root, "sky.jpg").getParent().getParent()).performClick();
            settle(screen);
            snapshot(screen, "vault-selection");
            assertNull(find(screen.root, "HIDE"));
            find(screen.root, "UNHIDE").performClick();
            AlertDialog move = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(shadowOf(move).getMessage().toString().contains("sky.jpg"));
            assertFalse(shadowOf(move).getMessage().toString().contains("river.mp4"));
            move.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            settle(screen);
            ((View)find(screen.root, "river.mp4").getParent().getParent()).performClick();
            find(screen.root, "DELETE (2)").performClick();
            AlertDialog remove = ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(shadowOf(remove).getMessage().toString().contains("river.mp4"));
            assertTrue(shadowOf(remove).getMessage().toString().contains("sky.jpg"));
            remove.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
            settle(screen);
            find(screen.root, "Lock now").performClick();
            assertFalse(find(screen.root, "UNHIDE").isShown());
            assertNull(find(screen.root, "sky.jpg"));
        }
    }
}
