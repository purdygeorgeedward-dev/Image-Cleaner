# Device checks before distribution

Use disposable test files in a separate test account. Avoid personal media. Record the device, Android version, provider and observed results. Never uninstall an existing vault to change signing keys without exporting and independently verifying every file first.

1. On Android 11, 13 and 14 or later, try no permission, partial access where offered, full access, and revocation. Check that the library changes after returning to the app. Test both Files and the system photo picker. Share a file from another app.
2. Place a JPEG with known EXIF tags in DCIM, a renamed copy on an SD card, a resized copy in a thumbnail folder, and a video in Movies. Add a folder containing unindexed media. Confirm path display, image and video details, pinch zoom, search, filters and grouping. Disconnect the folder and verify the grant is gone.
3. Compare a read-only cloud selection with a local copy. Confirm that inaccessible items do not get a direct delete button. Verify that a visually similar image is only suggested for manual review.
4. Cancel each remove flow at the app and Android prompts. Confirm the original survives. Then trash one test file and verify recoverability. Delete a different one and check the source, remaining copies and thumbnail suggestions. Check provider trash and cloud sync separately.
5. With a screen lock set, import a photo and a large seekable video. Cancel authentication once, then retry. Confirm the public originals remain after import. Play and seek inside the vault. Background the app, relaunch it, reboot and unlock again. Check recent-app previews.
6. Restore each file and compare SHA-256 independently with the original. Verify a second vault entry still restores after destroying the first. Test low storage, a disconnected provider and an interrupted transfer. Check that failures never remove the source.
7. Try JPEG compression on a rotated image, transparent PNG and animated image. Verify size, orientation and expected losses, and confirm the original is unchanged.
