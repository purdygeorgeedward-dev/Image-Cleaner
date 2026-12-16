package dev.imagecleaner;

import android.net.Uri;
import android.provider.MediaStore;
import java.util.Locale;

/** A reference, never a cached image. Paths are descriptive, not used for access. */
final class MediaItem {
    final Uri uri;
    final String name, mime, volume, folder, owner;
    final long size, modified;
    final boolean canDeleteDocument;

    MediaItem(Uri uri, String name, String mime, String volume, String folder,
          long size, long modified, String owner, boolean canDeleteDocument) {
        this.uri = uri;
        this.name = name == null || name.trim().isEmpty() ? "Unnamed item" : name;
        this.mime = mime == null ? "application/octet-stream" : mime;
        this.volume = volume;
        this.folder = folder;
        this.size = size;
        this.modified = modified;
        this.owner = owner;
        this.canDeleteDocument = canDeleteDocument;
    }

    boolean video() { return mime.startsWith("video/"); }

    boolean media() { return isMedia(uri); }

    static boolean isMedia(Uri uri) {
        var segments = uri.getPathSegments();
        return "content".equals(uri.getScheme()) && MediaStore.AUTHORITY.equals(uri.getAuthority()) && segments.size() == 4
                && (segments.get(1).equals("images") || segments.get(1).equals("video")) && segments.get(2).equals("media")
                && segments.get(3).matches("[0-9]+");
    }

    String storage() {
        if ("external_primary".equals(volume)) return "Internal shared storage";
        return volume == null ? "Provider · " + uri.getAuthority() : "Volume · " + volume;
    }

    String location() {
        return folder == null ? storage() : storage() + " / " + folder;
    }

    String folderName() {
        if (folder == null || folder.isEmpty()) return storage();
        String path = folder.endsWith("/") ? folder.substring(0, folder.length()-1) : folder;
        return path.substring(path.lastIndexOf('/') + 1);
    }

    // A tree may overlap MediaStore. Collapse only known paths on the same volume.
    String identity() {
        return volume != null && folder != null ? volume + ":" + folder + name : uri.toString();
    }

    boolean matches(String search) {
        return (name + " " + location() + " " + mime + " " + (owner == null ? "" : owner))
                .toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT));
    }
}
