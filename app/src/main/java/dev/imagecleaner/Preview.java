package dev.imagecleaner;

import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.os.*;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.concurrent.*;

/** Decode from the source. No on-disk image loader or thumbnail requests. */
final class Preview {
    private final Library library;
    private volatile int generation;
    private final ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> memory = new LruCache<>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getAllocationByteCount(); }
    };

    Preview(Library library) { this.library = library; }

    void show(ImageView view, MediaItem item, int edge) {
        clear(view);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String key = item.uri + ":" + item.modified + ":" + edge;
        Bitmap bitmap = memory.get(key);
        if (bitmap != null) {
            view.setImageBitmap(bitmap);
            return;
        }
        int token = generation;
        Object tokenId = new Object();
        view.setTag(R.drawable.gallery, tokenId);
        FutureTask<Void> task = new FutureTask<>(() -> {
            if (Thread.currentThread().isInterrupted() || generation != token) return null;
            Bitmap result = decode(library, item, edge);
            synchronized (memory) {
                if (result != null && generation == token) memory.put(key, result);
            }
            new Handler(Looper.getMainLooper()).post(() -> {
                if (generation != token || view.getTag() == null) return;
                if (view.getTag(R.drawable.gallery) != tokenId) return;
                if (result == null) {
                    view.setScaleType(ImageView.ScaleType.CENTER);
                    view.setImageResource(R.drawable.gallery);
                }
                else view.setImageBitmap(result);
            });
            return null;
        });
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setTag(task);
        pool.execute(task);
    }

    void clear(ImageView view) {
        if (view.getTag() instanceof FutureTask<?> old) {
            old.cancel(true);
            pool.remove(old);
        }
        view.setTag(null);
        view.setImageDrawable(null);
    }

    void purge() {
        generation++;
        pool.getQueue().clear();
        memory.evictAll();
    }

    void close() {
        purge();
        pool.shutdownNow();
    }

    static Bitmap decode(Library library, MediaItem item, int edge) {
        try {
            if (!item.video()) return image(library, item, edge);
            try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
                r.setDataSource(library.context, item.uri);
                return r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edge, edge);
            }
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap image(Library library, MediaItem item, int edge) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(library.resolver, item.uri),
                (decoder, info, source) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    double ratio = (double) edge / Math.max(w, h);
                    if (ratio < 1) decoder.setTargetSize(Math.max(1, (int) (ratio * w)),
                            Math.max(1, (int) (ratio * h)));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
    }
}
