package dev.imagecleaner;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.io.outputstream.ZipOutputStream;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.AesKeyStrength;
import net.lingala.zip4j.model.enums.CompressionMethod;
import net.lingala.zip4j.model.enums.EncryptionMethod;

/** Password-protected media copies. Never changes original files or the device vault. */
final class ZipArchives {
    static final String LOCATION = "Downloads/Image Cleaner/";
    private static final int MAX_ITEMS = 2000;
    private static final long MAX_MEDIA_BYTES = 32L * 1024 * 1024 * 1024;
    private static final long MAX_ZIP_BYTES = MAX_MEDIA_BYTES + 64L * 1024 * 1024;
    record Saved(Uri uri, String name) {}

    static Saved export(Library library, List<MediaItem> items, char[] password) throws IOException {
        requirePassword(password);
        if (items.isEmpty() || items.size() > MAX_ITEMS)
            throw new IOException("Select between 1 and " + MAX_ITEMS + " photos or videos.");
        // ZIP headers can reveal entry names; the media bytes use AES-256.
        List<String> names = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (MediaItem item : items) {
            if (!isMediaMime(item.mime)) throw new IOException("Only images and videos are supported.");
            String name = flatName(item.name);
            if (!isMediaMime(mimeFor(name))) {
                String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mime);
                if (extension == null) throw new IOException("Can't save this file type: " + item.name);
                name += "." + extension;
            }
            names.add(uniqueName(name, taken));
        }

        String name = "Image Cleaner " + UUID.randomUUID().toString().substring(0, 8) + ".zip";
        ContentResolver resolver = library.resolver;
        Uri out = stage(resolver, MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), name,
                android.os.Environment.DIRECTORY_DOWNLOADS + "/Image Cleaner/", "application/zip");
        boolean done = false;
        try {
            long remaining = MAX_MEDIA_BYTES;
            try (OutputStream raw = requireOutput(resolver, out);
                 ZipOutputStream zip = new ZipOutputStream(raw, password)) {
                for (int i = 0; i < items.size(); i++) {
                    try (InputStream source = library.open(items.get(i).uri)) {
                        zip.putNextEntry(parameters(names.get(i)));
                        remaining -= copy(source, zip, remaining);
                        zip.closeEntry();
                    }
                }
            }
            String actual = name;
            try (var cursor = resolver.query(out, new String[] {OpenableColumns.DISPLAY_NAME},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null)
                    actual = cursor.getString(0);
            }
            publish(resolver, out);
            done = true;
            return new Saved(out, actual);
        } finally {
            if (!done) discard(resolver, out);
        }
    }

    static List<Uri> restore(Library library, Uri archive, char[] password) throws IOException {
        requirePassword(password);
        ContentResolver resolver = library.resolver;
        File copy = File.createTempFile("restore-", ".zip", library.context.getCacheDir());
        List<Uri> staged = new ArrayList<>();
        boolean done = false;
        try {
            // Random access validates the central directory. The temporary file is still encrypted.
            try (InputStream in = library.open(archive);
                 OutputStream out = Files.newOutputStream(copy.toPath())) {
                copy(in, out, MAX_ZIP_BYTES);
            }
            try (ZipFile zip = new ZipFile(copy, password)) {
                var headers = zip.getFileHeaders();
                if (zip.isSplitArchive() || headers.isEmpty() || headers.size() > MAX_ITEMS)
                    throw new IOException("Choose a single ZIP containing up to " + MAX_ITEMS + " files.");
                long remaining = MAX_MEDIA_BYTES;
                for (var header : headers) {
                    if (header.isDirectory()) continue;
                    String rawName = header.getFileName();
                    // Never honor directories, links, or paths from an imported ZIP.
                    if (rawName == null || rawName.contains("/") || rawName.contains("\\"))
                        throw new IOException("This ZIP contains unsupported nested file paths.");
                    String name = flatName(rawName);
                    String mime = mimeFor(name);
                    if (!isMediaMime(mime) || !header.isEncrypted()
                            || header.getEncryptionMethod() != EncryptionMethod.AES)
                        throw new IOException("Choose an AES-encrypted ZIP of photos and videos.");
                    if (header.getUncompressedSize() < 0 || header.getUncompressedSize() > remaining)
                        throw new IOException("Restored files are too large.");
                    boolean video = mime.startsWith("video/");
                    Uri output = stage(resolver, video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                            : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), name,
                            (video ? "Movies" : "Pictures") + "/Image Cleaner/", mime);
                    staged.add(output);
                    try (InputStream in = zip.getInputStream(header);
                         OutputStream out = requireOutput(resolver, output)) {
                        long count = copy(in, out, remaining); // EOF verifies the entry's authentication code.
                        if (count != header.getUncompressedSize()) throw new IOException("ZIP entry length differs.");
                        remaining -= count;
                    }
                }
            }
            if (staged.isEmpty()) throw new IOException("No photos or videos found.");
            for (Uri output : staged) publish(resolver, output);
            done = true;
            return Collections.unmodifiableList(staged);
        } finally {
            if (!done) for (Uri output : staged) discard(resolver, output);
            // Never writes decrypted contents to the cache.
            try { Files.deleteIfExists(copy.toPath()); } catch (IOException | RuntimeException ignored) {}
        }
    }

    static ZipParameters parameters(String name) {
        ZipParameters params = new ZipParameters();
        params.setFileNameInZip(name);
        params.setCompressionMethod(CompressionMethod.DEFLATE);
        params.setEncryptFiles(true);
        params.setEncryptionMethod(EncryptionMethod.AES);
        params.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256);
        return params;
    }

    static String flatName(String name) {
        String safe = name.replaceAll("[/\\\\\\p{Cntrl}]", "_").trim();
        return safe.isEmpty() || ".".equals(safe) || "..".equals(safe) ? "media" : safe;
    }

    static String uniqueName(String name, Set<String> taken) {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        String candidate = name;
        for (int n = 2; !taken.add(candidate.toLowerCase(Locale.ROOT)); n++)
            candidate = stem + " (" + n + ")" + ext;
        return candidate;
    }

    private static boolean isMediaMime(String mime) {
        return mime != null && (mime.startsWith("image/") || mime.startsWith("video/"));
    }

    private static String mimeFor(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? null : MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static void requirePassword(char[] password) throws IOException {
        if (password == null || password.length == 0) throw new IOException("Enter an archive password.");
    }

    static long copy(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        long total = 0;
        try {
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (read > max - total) throw new IOException("Archive exceeds the supported size.");
                out.write(buffer, 0, read);
                total += read;
            }
        } finally {
            Arrays.fill(buffer, (byte) 0);
        }
        return total;
    }

    private static Uri stage(ContentResolver resolver, Uri collection, String name,
            String folder, String mime) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri out = resolver.insert(collection, values);
        if (out == null) throw new IOException("Android couldn't create an output file.");
        return out;
    }

    private static OutputStream requireOutput(ContentResolver resolver, Uri uri) throws IOException {
        OutputStream out = resolver.openOutputStream(uri, "w");
        if (out == null) throw new IOException("Android didn't open the output file.");
        return out;
    }

    private static void publish(ContentResolver resolver, Uri uri) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        if (resolver.update(uri, values, null, null) != 1) throw new IOException("Android couldn't publish the file.");
    }

    private static void discard(ContentResolver resolver, Uri output) {
        try { resolver.delete(output, null, null); } catch (RuntimeException ignored) {}
    }
}
