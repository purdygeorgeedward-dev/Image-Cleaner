package dev.imagecleaner;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import java.io.*;
import java.util.*;

final class Exports {
    static String jpegName(String name) {
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0,dot) : name) + "-small.jpg";
    }

    static byte[] compress(Library library, MediaItem item, int quality) throws IOException {
        Bitmap source = Preview.image(library, item, 2560);
        Bitmap rgb = source;
        try {
            if (source.hasAlpha()) {
                rgb = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(rgb);
                c.drawColor(Color.WHITE);
                c.drawBitmap(source, 0, 0, null);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!rgb.compress(Bitmap.CompressFormat.JPEG, quality, out)) throw new IOException();
            return out.toByteArray();
        } finally {
            if (rgb != source) rgb.recycle();
            source.recycle();
        }
    }

    /** Publish only after re-reading and verifying the staged copy. Never replace an original. */
    static Uri publish(Library library, String name, String mime, InputStream source, byte[] digest)
            throws IOException {
        boolean video = mime.startsWith("video/");
        Uri collection = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name.replace('/', '_').replace('\\','_'));
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, (video ? "Movies" : "Pictures") + "/Image Cleaner/");
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        ContentResolver resolver = library.resolver;
        Uri output = resolver.insert(collection, values);
        if (output == null) throw new IOException();
        boolean committed = false;
        try {
            try (OutputStream out = resolver.openOutputStream(output, "w")) {
                if (out == null) throw new IOException();
                byte[] bytes = new byte[128 * 1024];
                int n;
                while ((n = source.read(bytes)) != -1) out.write(bytes, 0, n);
            }
            String actual = Copies.hash(library.open(output), new CancellationSignal());
            if (!actual.equals(Base64.getEncoder().encodeToString(digest))) throw new IOException("Copy differs");
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(output, values, null, null) != 1) throw new IOException();
            committed = true;
            return output;
        } finally {
            if (!committed) resolver.delete(output, null, null);
        }
    }
}
