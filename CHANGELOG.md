# Changelog

## 0.1.2-beta — 2026-12-08

### Security & Fixes

- **Vault concurrency & key isolation**: protected master key, state JSON, and hold lifecycle with synchronization; every crypto operation uses an isolated key copy zeroed in `finally` so background lock cannot zero an in-flight encryption key.
- **Vault auto-lock & throttle hardening**: bounded external-activity hold window (`2 min`) with automatic foreground expiry, exception-safe `release()` around pickers/share sheets, monotonic `elapsedRealtime` PIN lockout backing, disabled fingerprint/backspace controls while locked out or busy, graceful Keystore failure handling (`PinResult.Error`), and strict path/filename sanitization in `decryptForShare` and `moveOut`.
- **Vault memory & crypto reliability**: moved `ZoomableVaultImage` thumbnail lookup off the main thread, zeroed temporary decrypted buffers (and switched >16 MiB vault photos to streaming `BitmapFactory` decode with EXIF orientation), fixed FD leaks on invalid `ItemFile.Reader`/`Backup.Reader` headers, and added strict bounds checks in `ItemFile.Reader.read` and `VaultDataSource`.
- **Updater hardening**: enforced trusted GitHub HTTPS host checks across all redirect hops, added anti-rollback `longVersionCode` verification, failed closed if a `.apk.sha256` sidecar cannot be fetched, and disconnected active `HttpURLConnection` streams immediately on coroutine cancellation.
- **Media & shell reliability**: serialized `AppState.request()` with a `Mutex`, unregistered `MediaRepo`'s `ContentObserver` in `onDestroy()`, protected `Places` against double-resume crashes and non-atomic/multiline cache writes, avoided truncating Motion Photo trailers in `stripGps` while invalidating cached `Places`, and guarded `AudioManager` max volume division in `VideoPlayer`.

## 0.1.1-beta — 2026-12-08

### Added

- **In-app updates**: checks GitHub Releases (`rakarmadi/ngallery`) quietly once per day and manually from **Album → Pembaruan aplikasi** (or the wide sidebar), with HTTPS validation, SHA-256 checksum check, package name check, and signing certificate verification before invoking the system installer.
- **Private share**: option to share a metadata-free re-encoded JPEG copy (up to 24 MP) alongside sharing the original file.
- **Search filters**: exact duplicate detection (same size + SHA-256), Screenshot and GIF filters, and manual location reindexing via the search bar overflow menu.

### Improved

- **Vault & UI polish**: fixed `MoveToVaultDialog` viewport width overflow, added vertical scrolling to vault setup/unlock/export/change-PIN forms, clamped zoomed minimap height to status-bar insets, removed dead `Info` button in `VaultViewer`, unified Vault selection/badge/immersive chrome with the main gallery, improved media overlay scrim contrast and `48.dp` touch targets, and cleaned up internal API jargon from user-facing copy.

## 0.1.0-beta — 2026-10-14

First beta release. Sideload distribution, arm64 only, optimized for Galaxy S26. Requires Android 11+. UI in Indonesian.

### Included

- **Timeline**: all photos and videos from MediaStore, grouped by day (month mode at 10 columns), pinch to change columns, fast scroller, filter chips (Semua / Video / Favorit), video duration, favorite and Motion Photo badges.
- **Selection**: long-press and drag to select, select a whole day, share, favorite, move to an album, move to the locked folder, and trash with Urungkan.
- **Albums**: albums are folders (`BUCKET_ID`), pinning, new album, Favorit / Video / Folder terkunci / Sampah.
- **Trash**: the MediaStore trash grouped by days left, Pulihkan semua, Kosongkan.
- **Viewer**: swipe pager, filmstrip, swipe down to close, tiled zoom for very large photos (`BitmapRegionDecoder`) with a minimap, Ultra HDR photos shown in the window's HDR mode, Motion Photo playback on long-press (Google XMP and Samsung SEF), EXIF detail sheet, remove location data, open on a map, edit with another app, set as wallpaper.
- **Video player**: Media3 with hardware decoding, ±10 s double-tap, hold for 2×, volume and brightness drag, speed, embedded subtitle tracks, a same-name `.srt`/`.vtt` next to the video loaded automatically (or pick one), rotation, picture-in-picture, HDR video mode.
- **Locked folder**: AES-256-GCM chunked encryption into app storage, a separate 6-digit nGallery PIN (Keystore-bound, wrong-PIN delays), optional fingerprint, `FLAG_SECURE`, locks on background and screen off, videos play straight from the encrypted file, move in/out, share, permanent delete.
- **Backup `.ngv`**: password-protected export and restore (merges and skips duplicates), backup reminder banner.
- **Wide screens and DeX** (≥ 840dp): sidebar, large grid, detail panel, right-click menu, keyboard shortcuts, drag photos to other apps.
- **Kelola media** (`MANAGE_MEDIA`, optional): trash, favorite, delete, and move without system dialogs.

### Known limitations

- A photo or video moved out of the locked folder gets its capture date from EXIF. Files without EXIF dates show the move-out time, because MediaStore does not let apps set `DATE_TAKEN`.
- No HDR filter chip: MediaStore has no gainmap column, and checking every file would be slow.
- Not included: photo editor (uses another app through `ACTION_EDIT`), cloud sync, and face/object search.
