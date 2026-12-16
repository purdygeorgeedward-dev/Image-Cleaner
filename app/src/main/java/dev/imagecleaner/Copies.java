package dev.imagecleaner;

import android.os.CancellationSignal;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.function.IntConsumer;

/** Compares exactly the bytes a provider exposes. No fingerprint database is written. */
final class Copies {
    interface Reader { InputStream open(MediaItem image) throws IOException; }

    static String hash(InputStream source, CancellationSignal stop) throws IOException {
        try (InputStream in = source) {
            MessageDigest digest = digest();
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) != -1) {
                stop.throwIfCanceled();
                digest.update(buffer, 0, n);
            }
            return Base64.getEncoder().encodeToString(digest.digest());
        }
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static final class Result {
        final List<List<MediaItem>> groups = new ArrayList<>();
        final List<MediaItem> leads = new ArrayList<>();
        int unreadable, compared;
    }

    static Result find(List<MediaItem> items, Reader reader, MediaItem target, String fingerprint,
                       CancellationSignal stop, IntConsumer progress) {
        Result result = new Result();
        Map<Long, Integer> sizes = new HashMap<>();
        boolean hasUnknown = false;
        for (MediaItem p : items) {
            sizes.merge(p.size, 1, Integer::sum);
            if (p.size < 0) hasUnknown = true;
        }
        Map<String, List<MediaItem>> matches = new LinkedHashMap<>();
        int position = 0;
        for (MediaItem p : items) {
            stop.throwIfCanceled();
            progress.accept(++position);
            if (target != null && target.uri.equals(p.uri)) continue;
            boolean candidate = target == null
                    ? hasUnknown || sizes.get(p.size) > 1
                    : target.size < 0 || p.size < 0 || target.size == p.size;
            if (candidate) {
                try {
                    String key = hash(reader.open(p), stop);
                    result.compared++;
                    if (target == null || key.equals(fingerprint)) {
                        matches.computeIfAbsent(key, unused -> new ArrayList<>()).add(p);
                        continue;
                    }
                } catch (IOException | RuntimeException e) {
                    stop.throwIfCanceled();
                    result.unreadable++;
                }
            }
            if (target != null && stem(p.name).equals(stem(target.name))) result.leads.add(p);
        }
        for (List<MediaItem> group : matches.values()) {
            if (target != null || group.size() > 1) result.groups.add(group);
        }
        return result;
    }

    private static String stem(String name) {
        int dot = name.lastIndexOf('.');
        return (dot < 1 ? name : name.substring(0, dot)).toLowerCase(Locale.ROOT);
    }
}
