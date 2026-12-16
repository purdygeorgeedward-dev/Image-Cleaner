package dev.imagecleaner;

import android.graphics.*;
import android.os.CancellationSignal;
import java.util.*;
import java.util.function.IntConsumer;

/** A hint for manual review only. Never used for deletion or equality decisions. */
final class ThumbnailCheck {
    private static final int MAX_BYTES = 512 * 1024;
    record Signature(long edges, int red, int green, int blue) {
        boolean similar(Signature other) {
            int difference = Math.abs(red - other.red) + Math.abs(green - other.green)
                    + Math.abs(blue - other.blue);
            return difference < 70 && Long.bitCount(edges ^ other.edges) <= 8;
        }
    }
    record Reference(Signature original, Signature square) {}
    final List<MediaItem> possible = new ArrayList<>();
    int checked, failed;

    static Reference reference(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight(), s = Math.min(w, h);
        Signature full = signature(bitmap, new Rect(0, 0, w, h));
        return new Reference(full, signature(bitmap,
                new Rect((w-s)/2, (h-s)/2, (w-s)/2 + s, (h-s)/2 + s)));
    }

    // Store only 64 brightness comparisons and mean colour in memory.
    private static Signature signature(Bitmap bitmap, Rect src) {
        Bitmap scaled = Bitmap.createBitmap(9, 8, Bitmap.Config.ARGB_8888);
        new Canvas(scaled).drawBitmap(bitmap, src, new Rect(0,0,9,8), new Paint(Paint.FILTER_BITMAP_FLAG));
        long bits = 0;
        int r = 0, g = 0, b = 0;
        for (int y = 0; y < 8; y++) {
            int previous = 0;
            for (int x = 0; x < 9; x++) {
                int pixel = scaled.getPixel(x, y);
                r += Color.red(pixel);
                g += Color.green(pixel);
                b += Color.blue(pixel);
                int brightness = 3*Color.red(pixel) + 6*Color.green(pixel) + Color.blue(pixel);
                if (x > 0) bits = (bits << 1) | (brightness > previous ? 1 : 0);
                previous = brightness;
            }
        }
        scaled.recycle();
        return new Signature(bits, r/72, g/72, b/72);
    }

    static ThumbnailCheck scan(Library library, MediaItem target, Reference ref, CancellationSignal stop,
                               IntConsumer progress) {
        Library.Index index = library.scan(stop);
        ThumbnailCheck result = new ThumbnailCheck();
        result.failed = index.skipped;
        for (MediaItem p : index.items) {
            stop.throwIfCanceled();
            if (p.video() || p.uri.equals(target.uri)) continue;
            if ((p.size < 0 || p.size > MAX_BYTES) && !p.matches("thumb")) continue;
            Bitmap bitmap = Preview.decode(library, p, 128);
            if (bitmap == null) {
                result.failed++;
                continue;
            }
            Signature candidate = signature(bitmap, new Rect(0,0,bitmap.getWidth(),bitmap.getHeight()));
            bitmap.recycle();
            if (ref.original.similar(candidate) || ref.square.similar(candidate)) result.possible.add(p);
            progress.accept(++result.checked);
        }
        return result;
    }
}
