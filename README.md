# Image Cleaner

[Download the signed Android preview APK](https://github.com/purdygeorgeedward-dev/Image-Cleaner/releases/download/v0.1.0-preview/Image-Cleaner-0.1.0-preview.apk) · [Release notes and checksum](https://github.com/purdygeorgeedward-dev/Image-Cleaner/releases/tag/v0.1.0-preview)

An Android 11+ gallery for finding photos and videos, understanding where they came from, checking for copies and deciding what to keep. This is an early preview. Test with disposable files first and keep an independent backup of anything important.

> **Deletion disclaimer**
>
> Deletion can be permanent and may propagate to synced devices. Image Cleaner cannot guarantee complete erasure. Private app caches, system thumbnails, edited versions, messages, cloud backups, trash and flash storage remnants can survive. A missing listing can also mean access was revoked. An empty search only describes the files Android and your providers exposed.

## Find a file from an upload dialog

1. Tap **Inspect** and pick the file through Files or the Android photo picker. You can also share one photo or video directly to Image Cleaner.
2. Check **Location** and **Source**. For a mounted local volume the app can show a folder and path. Some pickers expose only a provider and a content URI. Android may withhold the originating app, GPS data or the original version.
3. Tap **Find matching files**. A matching library entry may reveal the local folder. Equal SHA-256 values can identify a renamed copy or two references to one physical file. Provider conversion and location redaction can change the bytes.
4. To widen the search, use the sliders in the top bar to manage access or add a folder. A folder grant persists until disconnected or revoked. The app searches subfolders the provider exposes, including unindexed media. Disconnect a folder from the same menu.

Pinch the grid to change the number of columns. Search names, folders, formats and visible owner packages. Filter photos, videos or thumbnail folders and sort by date, size or name. **Copies** groups matching files across the accessible library. Comparing files and generating previews can download data through a remote provider.

## Remove or protect a file

- **Remove file** offers Android trash or a direct deletion request for media library items. Android may prompt again. Writable documents use the provider's delete action, which can affect a cloud original. Read-only selections must be removed through the source app or an accessible library entry.
- **Check remaining files** uses the pre-removal digest held in memory. **Check for thumbnails** compares brightness patterns and average colour in small images up to 512 KiB and files matching “thumb”. It uses one representative frame for a video. Suggestions can be wrong or incomplete. Open each result to review it. No match is removed automatically.
- **Save to vault** encrypts the bytes delivered by the provider. For shared library files the app requests original metadata access first. It decrypts and checks the staged file against the source digest before committing it. Check the encrypted copy in **Vault** before removing a public original. Trash can still show a recoverable copy.
- **Vault** requires the device PIN, pattern or password. View images or play videos inside the vault. **Restore** creates a verified public copy in Pictures/Image Cleaner or Movies/Image Cleaner. Other apps may sync that copy. **Destroy** removes an individual vault key and its encrypted file. It does not affect other copies.
- **Compress a copy** makes a new JPEG, with an adjustable quality setting and maximum edge of 2560 pixels. Review the size before saving publicly or to the vault. Transparency is flattened onto white. Animation, motion and original metadata are lost. Video vault transfers preserve the supplied bytes. This version does not transcode video.

## Privacy and recovery

The app requests no Internet or all-files permission. It has no analytics, account or server. Gallery previews, comparison hashes and scan results are kept in memory. Android and source providers may independently keep caches, recent items or logs. App windows request screenshot protection. Preferences record the disclaimer acknowledgement and grid density. App backup and transfer are disabled.

Vault data lives in private no-backup storage. A separate Android Keystore AES key protects each encrypted header, including the name, format and random 256-bit file key. AES-GCM authenticates 512 KiB chunks and a length and digest trailer. The format allows video seeking without exporting a plaintext file. The screen locks on leaving the vault. Keystore operations use a five-minute device credential authorization window. Hardware backing depends on the device.

**Keep a separate backup.** Anyone with the device credential can unlock the vault. Uninstalling, clearing app data, resetting the screen lock or losing the device can make files unrecoverable. There is no password reset or cloud recovery. This custom file format has not had an independent security audit. Do not entrust the only copy of a file to a preview.

## Build and test

[GitHub Actions](https://github.com/purdygeorgeedward-dev/Image-Cleaner/actions/workflows/android.yml) runs tests and lint and produces an unsigned release for offline signing. For installation, use the signed APK in Releases. The private signing key stays outside GitHub.

Use JDK 17 or 21, Android SDK platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` or configure the SDK path in Android Studio.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The installable development build is `app/build/outputs/apk/debug/app-debug.apk`. For distribution, run `./gradlew assembleRelease` and sign the unsigned APK with a securely backed-up Android signing key. Updates require the same signing identity. Never commit keys or passwords.

Tests cover Android startup, picker routing, gallery gestures, folder navigation, deletion confirmation, media indexing, byte comparisons, thumbnail suggestions, image compression and cryptographic round trips and corruption. Robolectric uses simulated providers. Complete the [device checks](DEVICE-CHECKS.md) before relying on real device behaviour.
