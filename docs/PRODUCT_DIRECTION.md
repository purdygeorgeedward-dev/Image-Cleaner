# Image Cleaner — product direction and cleanup requirements

**December 26, 2026 — owner clarification.** This describes the intended product, not a claim about the currently released preview. It is a documentation update only.

## Purpose

Image Cleaner is a cleanup utility, not merely an image gallery or a file identifier. Its purpose is to help the owner locate unwanted images, understand where their accessible copies live, and make informed, explicit removal choices. Discovery alone is not completion.

## Desired experience

- **Location and source:** Display the actual folder or connected cloud provider/account associated with each accessible image. Show the provider's identifier or location when the original path is unavailable. Distinguish separate copies from multiple references to the same item.
- **Copies:** Group matching images (and applicable thumbnails) so the owner can review all accessible sources together. Make it clear when a result is only a possible match rather than an established duplicate.
- **Orphaned or “ghost” thumbnails:** Surface orphaned thumbnails in storage that the owner has granted access to. A thumbnail may remain after its original is gone. Treat suggested matches as review candidates; do not delete based on similarity alone.
- **Cloud storage:** Include user-authorized supported cloud accounts and folders rather than limiting discovery to Android's media gallery. Use provider-supported access and removal operations; make synced-delete and provider trash/retention behavior clear. Treat unavailable providers and insufficient permissions as coverage limits.
- **Batch removal:** Multi-select, review the count and locations, and remove the selected items in one explicit user-confirmed operation. Offer trash or direct deletion according to each provider's supported behavior. Display successful, failed, skipped, inaccessible, and still-pending items individually; never report a successful removal solely because an item disappears from a gallery view.
- **Permanent deletion / “shredding”:** The owner requested permanent removal and a distinct shredding concept. Do not label an operation secure or irrecoverable without a reliable guarantee from the storage provider. Android flash storage, cloud services, caches, retention and backups have independent lifecycles. A direct provider deletion is not proof that all copies or remnants have been destroyed.

## Boundaries

The app operates on data the owner is entitled to manage and that Android and the selected cloud providers expose through supported permissions. It does not bypass app-private storage, system controls, administrative restrictions, or access permissions. No automatic deletion, no hidden destructive operations, and no broad claims of guaranteed erasure. Keep recovery options and important-file safeguards clear.

## Acceptance criteria for a future release

1. Given disposable test images across authorized local folders and a supported connected cloud account, list the source and distinguish duplicates.
2. When an accessible orphaned thumbnail is found, identify it accurately as a candidate for user review rather than an original photo.
3. Select multiple unwanted test files and review their locations before confirming a batch removal.
4. Report results accurately for mixed successful, failed and read-only/provider-managed items. No unselected files are changed.
5. Explain cloud sync, trash and unavailable locations without representing a partial scan as complete.
6. Validate behavior on a real Android device before claiming the intended workflow is complete.

## Scope and status

This direction does not authorize an implementation, new build, public APK release, cloud integration, or changes to the existing app design. Preserve the existing repository and preview; evaluate the current source against the above requirements before choosing the next implementation work.
