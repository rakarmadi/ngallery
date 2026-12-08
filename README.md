# nGallery

An Android gallery optimized for Galaxy S26 (arm64, sideload). Built with Kotlin, Compose, Material 3, and Media3. Requires Android 11+ (`minSdk 30`, `targetSdk 36`). UI language: Indonesian.

## Build

```sh
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest   # requires a connected device/emulator
```

Release builds include only `arm64-v8a`; debug builds also include `x86_64` for emulators. The app has no native code of its own.

Release signing reads these settings from `local.properties` (excluded from Git):

```properties
ngallery.keystore=ngallery-release.jks
ngallery.keystore.password=...
ngallery.key.alias=ngallery
ngallery.key.password=...
```

Back up `ngallery-release.jks` and `local.properties`. Losing the signing key prevents updates over existing installations, and an uninstall deletes the locked folder.

## Baseline Profile

```sh
ANDROID_SERIAL=<device> ./gradlew :app:generateReleaseBaselineProfile
# On an x86_64 emulator:
ANDROID_SERIAL=emulator-5554 ./gradlew -Pngallery.emulator :app:generateReleaseBaselineProfile
```

Generated profiles go to `app/src/release/generated/baselineProfiles/`. Commit them and regenerate after major UI changes.

`GalleryBenchmark` in `baselineprofile/` measures cold start and timeline frame timing. Run the benchmark on a physical device with media access and a representative library, e.g. `ANDROID_SERIAL=<device> ./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.raka.ngallery.baselineprofile.GalleryBenchmark`. Record device, Android version, media count, and results before comparing changes. Benchmark installation can replace an existing app build; back up the locked folder first.

## Design

`mockup/index.html` is the reviewed UI spec (15 screens, open it in a browser).

- `media/` — MediaStore is the only index: `MediaRepo` (one query for images and videos, albums = `BUCKET_ID`, trash/favorite/delete/write through `MediaStore.create*Request`), `Thumbs` (system thumbnail cache + in-memory LRU), `MotionPhoto` (embedded MP4 in Google and Samsung motion photos), `Places` (GPS from EXIF + reverse geocoding for search).
- `ui/` — timeline grid, albums, trash, search, viewer (tiled zoom for 200 MP photos, Ultra HDR window mode), video player (Media3, gestures, PiP), locked folder, wide layout for DeX (≥ 840dp).
- `vault/` — the locked folder.

Search includes exact duplicate detection (same file size and SHA-256; unreadable files are reported), GIF and screenshot filters, and a manual location reindex. Duplicate detection reads candidate files and never deletes anything automatically.

Sharing from the viewer or selection offers the original or a metadata-free JPEG copy. The latter re-encodes JPEG photos up to 24 MP, so quality may change and HDR/motion data are discarded; video and other formats are not supported. Temporary copies remain in app cache for at least 24 hours and are cleaned on a subsequent app launch or share. Original files are unchanged.

With the optional **Kelola media** special access (`MANAGE_MEDIA`, Android 12+), trash, favorite, delete, and move run without a system confirmation dialog.

In-app updates check GitHub Releases (`rakarmadi/ngallery`) quietly once per day and on demand from **Album → Pembaruan aplikasi** (or the wide sidebar). Downloaded APKs are verified for HTTPS transport, SHA-256 digest (asset digest or `.apk.sha256` sidecar), package name, and matching signing certificate before invoking the system installer.

## Locked folder

Items are encrypted into app-private storage and removed from MediaStore, so other apps cannot see them.

- One random 256-bit master key encrypts everything through per-file keys.
- The master key is stored wrapped twice in `noBackupFilesDir/vault.json`:
  - **PIN**: `seal(PBKDF2-HMAC-SHA256(PIN, salt, 200 000), MK)`, encrypted again with a non-exportable Android Keystore key. A copied file cannot be brute-forced off the phone.
  - **Fingerprint** (optional): a Keystore key bound to `BIOMETRIC_STRONG` and invalidated when fingerprints are added. The phone PIN cannot open the folder.
- Wrong PINs: a 30 s wait after 5 failures, then 5 min, then 1 h. Data is never wiped.
- The folder locks when the app goes to the background or the screen turns off. Vault screens use `FLAG_SECURE`.

Item file (`filesDir/vault/<id>.bin`):

```
"NGVI" | u8 1 | u32 chunkSize (65536) | 8-byte prefix | u16 len | seal(MK, fileKey) | chunk stream
chunk stream frame = u32 plaintextLength | AES-256-GCM(chunk) + tag
nonce = prefix | u32 index,  AAD = u32 index | u8 final
```

All frames except the last are full, and the last is always shorter than the chunk size. Reordering, dropping, or truncating frames fails authentication. Videos play straight from these files: `VaultDataSource` maps Media3 seeks to chunks. Metadata (`.meta`) and the 512 px thumbnail (`.thumb`) are separate sealed blobs. Plaintext only touches disk in `cacheDir/share/` while sharing, and that directory is deleted on lock.

### Backup `.ngv`

Uninstalling the app, clearing app data, resetting the phone, or forgetting the PIN loses the locked folder. The only way to recover is a `.ngv` backup plus its password.

```
"NGV1" | u8 1 | 16-byte salt | u32 iterations (600 000) | 8-byte prefix | u32 chunkSize (1 MiB) | chunk stream
plaintext = "NGVC" | { u8 1 | u32 len | meta JSON | u32 len | thumb | u64 len | content }* | u8 0
key = PBKDF2-HMAC-SHA256(password, salt, iterations)
```

The backup password is separate from the PIN, has at least 10 characters, and is never stored. A restore merges the backup into the folder and skips duplicates by SHA-256, so it works on a new phone.

## License

MIT (`LICENSE`).
