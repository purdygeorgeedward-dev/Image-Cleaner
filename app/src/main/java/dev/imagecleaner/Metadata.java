package dev.imagecleaner;

import static androidx.exifinterface.media.ExifInterface.*;
import androidx.exifinterface.media.ExifInterface;
import android.Manifest;
import android.graphics.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.media.MediaMetadataRetriever;
import java.io.*;
import java.util.*;

final class Metadata {
    final Map<String, String> fields = new LinkedHashMap<>();
    boolean original;

    private void add(String name, String value) {
        if (value != null && !value.trim().isEmpty()) fields.put(name, value);
    }

    static Uri source(Library lib, MediaItem p) {
        return p.media() && lib.granted(Manifest.permission.ACCESS_MEDIA_LOCATION)
                ? MediaStore.setRequireOriginal(p.uri) : p.uri;
    }

    static Metadata read(Library lib, MediaItem item) {
        Metadata info = new Metadata();
        Uri uri = source(lib, item);
        try {
            if (item.video()) info.video(lib, uri);
            else info.image(lib, uri);
            info.original = !uri.equals(item.uri);
        } catch (Exception e) {
            if (!uri.equals(item.uri)) {
                try {
                    if (item.video()) info.video(lib, item.uri);
                    else info.image(lib, item.uri);
                } catch (Exception ignored) {}
            }
        }
        return info;
    }

    private void video(Library lib, Uri uri) throws IOException {
        try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            r.setDataSource(lib.context, uri);
            String width = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String height = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (width != null && height != null) add("Dimensions", width + " × " + height);
            String duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (duration != null) add("Duration", android.text.format.DateUtils.formatElapsedTime(
                    Long.parseLong(duration) / 1000));
            add("Recorded", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE));
            add("Location", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION));
            add("Bit rate (bit/s)", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE));
            add("Capture fps", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE));
            add("Rotation", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            add("Audio", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
            add("Title", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
        }
    }

    private void image(Library lib, Uri uri) throws IOException {
        try (InputStream stream = lib.open(uri)) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(stream, null, options);
            if (options.outWidth > 0) add("Dimensions", options.outWidth + " × " + options.outHeight);
        }
        try (InputStream stream = lib.open(uri)) {
            ExifInterface exif = new ExifInterface(stream);
            add("Captured", exif.getAttribute(TAG_DATETIME_ORIGINAL));
            add("Time offset", exif.getAttribute(TAG_OFFSET_TIME_ORIGINAL));
            add("Manufacturer", exif.getAttribute(TAG_MAKE));
            add("Camera", exif.getAttribute(TAG_MODEL));
            add("Lens", exif.getAttribute(TAG_LENS_MODEL));
            add("Software", exif.getAttribute(TAG_SOFTWARE));
            add("Author", exif.getAttribute(TAG_ARTIST));
            add("Copyright", exif.getAttribute(TAG_COPYRIGHT));
            add("ISO", exif.getAttribute(TAG_PHOTOGRAPHIC_SENSITIVITY));
            add("Aperture", exif.getAttribute(TAG_F_NUMBER));
            add("Exposure (s)", exif.getAttribute(TAG_EXPOSURE_TIME));
            add("Focal length (mm)", exif.getAttribute(TAG_FOCAL_LENGTH));
            add("Orientation", exif.getAttribute(TAG_ORIENTATION));
            double[] location = exif.getLatLong();
            if (location != null) add("GPS coordinates", String.format(Locale.ROOT, "%.6f, %.6f",
                    location[0], location[1]));
            add("Embedded thumbnail", exif.hasThumbnail() ? "Present" : "Not reported");
        }
    }
}
