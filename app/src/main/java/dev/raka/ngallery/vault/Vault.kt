package dev.raka.ngallery.vault

import android.app.KeyguardManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.raka.ngallery.media.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.job

@Immutable
data class VaultMeta(
    val name: String,
    val mime: String,
    val taken: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    /** Original RELATIVE_PATH, used when the item is moved back out. */
    val path: String,
    val sha256: String,
    val added: Long,
) {
    val video get() = mime.startsWith("video/")

    fun json(): ByteArray = JSONObject()
        .put("name", name).put("mime", mime).put("taken", taken).put("size", size).put("width", width).put("height", height)
        .put("durationMs", durationMs).put("path", path).put("sha256", sha256).put("added", added)
        .toString().toByteArray()

    companion object {
        fun parse(b: ByteArray): VaultMeta = JSONObject(String(b)).run {
            VaultMeta(
                getString("name"), getString("mime"), getLong("taken"), getLong("size"), optInt("width"), optInt("height"),
                optLong("durationMs"), optString("path"), getString("sha256"), optLong("added"),
            )
        }
    }
}

@Immutable
data class VaultItem(val id: String, val meta: VaultMeta)

sealed interface PinResult {
    data object Ok : PinResult
    data class Wrong(val leftBeforeWait: Int) : PinResult
    data class Wait(val untilMs: Long) : PinResult
    data class Error(val message: String) : PinResult
}

/**
 * Locked folder. One random 256-bit master key (MK) encrypts every item (through per-file keys, see ItemFile).
 * MK is stored wrapped twice in noBackupFilesDir/vault.json:
 *  - pin: Keystore("ngallery_vault_pin").encrypt( seal(PBKDF2(PIN, salt, 200k), MK) ). The Keystore layer means a copied
 *    file cannot be brute-forced off the phone; the 6-digit PIN alone would fall in minutes.
 *  - bio: Keystore("ngallery_vault_bio", biometric-bound, invalidated by new enrollments).encrypt(MK).
 * Lock = MK zeroed, thumbnail cache and shared plaintext copies cleared.
 */
class Vault(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "vault").apply { mkdirs() }
    private val stateFile = File(ctx.noBackupFilesDir, "vault.json")
    val shareDir = File(ctx.cacheDir, "share")
    private val stateRead = runCatching {
        if (stateFile.exists()) JSONObject(stateFile.readText()).also {
            require(it.has("pin") && it.has("salt") && it.has("iterations"))
        } else {
            check(dir.listFiles().isNullOrEmpty())
            JSONObject()
        }
    }
    val stateCorrupt = stateRead.isFailure
    private var state: JSONObject = stateRead.getOrDefault(JSONObject())

    var setUp by mutableStateOf(state.has("pin"))
        private set
    var unlocked by mutableStateOf(false)
        private set
    var bioEnabled by mutableStateOf(state.has("bio"))
        private set
    var waitUntil by mutableLongStateOf(state.optLong("waitUntil"))
        private set
    var items by mutableStateOf<List<VaultItem>>(emptyList())
        private set
    var lastExport by mutableLongStateOf(state.optLong("lastExport"))
        private set

    private val lockObj = Any()
    private var mk: ByteArray? = null
    /** External activities launched by the vault (pickers, share sheet): app goes to background briefly but stays unlocked. */
    private var holds = 0
    private var holdDeadlineElapsed = 0L
    /** Monotonic lockout deadline (resists system clock changes while booted). */
    private var waitUntilElapsed = 0L

    private val thumbs = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** Remaining PIN lockout milliseconds across both persisted wall-clock and monotonic elapsed time. */
    fun remainingWaitMs(): Long = synchronized(lockObj) {
        val wall = waitUntil - System.currentTimeMillis()
        val mono = waitUntilElapsed - SystemClock.elapsedRealtime()
        maxOf(wall, mono).coerceAtLeast(0L)
    }

    // --- PIN / biometric ---------------------------------------------------------------------------------------

    fun createPin(pin: CharArray) {
        val key = VaultCrypto.random(VaultCrypto.KEY)
        try {
            synchronized(lockObj) {
                check(!stateCorrupt && !setUp) { "Vault state unavailable or already configured" }
                state = JSONObject()
                wrapPinLocked(key, pin)
                saveLocked()
                mk?.fill(0)
                mk = key.copyOf()
            }
            val loaded = readItemsWithKey(key)
            Snapshot.withMutableSnapshot {
                setUp = true
                bioEnabled = false
                unlocked = true
                items = loaded
            }
        } finally {
            key.fill(0)
        }
    }

    /** Re-wraps MK only; items are not re-encrypted. Vault must be unlocked. */
    fun changePin(pin: CharArray) {
        val key = copyKeyOrNull() ?: return
        try {
            synchronized(lockObj) {
                wrapPinLocked(key, pin)
                saveLocked()
            }
        } finally {
            key.fill(0)
        }
    }

    private fun wrapPinLocked(key: ByteArray, pin: CharArray) {
        val salt = VaultCrypto.random(16)
        val k = VaultCrypto.pbkdf2(pin, salt, PIN_ITERATIONS)
        try {
            val inner = VaultCrypto.seal(k, key, "pin".toByteArray())
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, pinKey()) }
            state.put("pin", b64(c.iv + c.doFinal(inner))).put("salt", b64(salt)).put("iterations", PIN_ITERATIONS)
        } finally {
            k.fill(0)
        }
    }

    /** Blocking (PBKDF2): call on Dispatchers.Default. */
    fun unlockWithPin(pin: CharArray): PinResult {
        val rem = remainingWaitMs()
        if (rem > 0L) return PinResult.Wait(System.currentTimeMillis() + rem)
        val (outer, salt, iterations) = synchronized(lockObj) {
            runCatching {
                Triple(unb64(state.getString("pin")), unb64(state.getString("salt")), state.getInt("iterations"))
            }.getOrNull()
        } ?: return PinResult.Error("Data folder terkunci tidak dapat dibaca. Gunakan backup .ngv jika tersedia.")
        if (outer.size < 12 + VaultCrypto.TAG) {
            return PinResult.Error("Data folder terkunci rusak. Gunakan backup .ngv jika tersedia.")
        }
        val inner = runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, pinKey(), GCMParameterSpec(128, outer, 0, 12))
                doFinal(outer, 12, outer.size - 12)
            }
        }.getOrElse {
            return PinResult.Error("Kunci perangkat tidak dapat dibaca. Gunakan backup .ngv jika tersedia.")
        }
        val k = VaultCrypto.pbkdf2(pin, salt, iterations)
        return try {
            val opened = VaultCrypto.open(k, inner, "pin".toByteArray())
            val loaded = try {
                synchronized(lockObj) {
                    mk?.fill(0)
                    mk = opened.copyOf()
                    state.put("fails", 0).put("waitUntil", 0)
                    waitUntilElapsed = 0L
                    saveLocked()
                }
                readItemsWithKey(opened)
            } finally {
                opened.fill(0)
            }
            Snapshot.withMutableSnapshot {
                waitUntil = 0L
                unlocked = true
                items = loaded
            }
            PinResult.Ok
        } catch (_: AEADBadTagException) {
            val now = System.currentTimeMillis()
            val (fails, newWaitUntil) = synchronized(lockObj) {
                val f = state.optInt("fails") + 1
                state.put("fails", f)
                var wu = waitUntil
                if (f % 5 == 0) {
                    val delayMs = when (f / 5) { 1 -> 30_000L; 2 -> 5 * 60_000L; else -> 60 * 60_000L }
                    wu = now + delayMs
                    waitUntilElapsed = SystemClock.elapsedRealtime() + delayMs
                    state.put("waitUntil", wu)
                }
                saveLocked()
                f to wu
            }
            Snapshot.withMutableSnapshot { waitUntil = newWaitUntil }
            if (fails % 5 == 0) PinResult.Wait(newWaitUntil) else PinResult.Wrong(5 - fails % 5)
        } finally {
            k.fill(0)
        }
    }

    /** Cipher to authenticate with BiometricPrompt before [enableBio]. Vault must be unlocked. */
    fun bioEnrollCipher(): Cipher {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.deleteEntry(BIO_KEY)
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(BIO_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build(),
        )
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, gen.generateKey()) }
    }

    fun enableBio(authenticated: Cipher) {
        val key = copyKeyOrNull() ?: return
        try {
            synchronized(lockObj) {
                state.put("bio", b64(authenticated.iv + authenticated.doFinal(key)))
                saveLocked()
            }
            bioEnabled = true
        } finally {
            key.fill(0)
        }
    }

    fun disableBio() {
        synchronized(lockObj) {
            state.remove("bio")
            saveLocked()
        }
        bioEnabled = false
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(BIO_KEY) }
    }

    /** Null when fingerprints changed (key invalidated): the bio wrap is dropped and the user must use the PIN. */
    fun bioUnlockCipher(): Cipher? {
        val raw = synchronized(lockObj) { state.optString("bio") }
        if (raw.isEmpty()) return null
        val blob = runCatching { unb64(raw) }.getOrNull() ?: return null
        if (blob.size < 12 + VaultCrypto.TAG) return null
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = ks.getKey(BIO_KEY, null) as? SecretKey ?: throw KeyPermanentlyInvalidatedException()
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12)) }
        } catch (_: KeyPermanentlyInvalidatedException) {
            disableBio()
            null
        }
    }

    fun unlockWithBio(authenticated: Cipher): Boolean {
        val raw = synchronized(lockObj) { state.optString("bio") }
        if (raw.isEmpty()) return false
        val blob = runCatching { unb64(raw) }.getOrNull() ?: return false
        if (blob.size < 12 + VaultCrypto.TAG) return false
        val opened = runCatching { authenticated.doFinal(blob, 12, blob.size - 12) }.getOrNull() ?: return false
        val loaded = try {
            synchronized(lockObj) {
                mk?.fill(0)
                mk = opened.copyOf()
                state.put("fails", 0).put("waitUntil", 0)
                waitUntilElapsed = 0L
                saveLocked()
            }
            readItemsWithKey(opened)
        } finally {
            opened.fill(0)
        }
        Snapshot.withMutableSnapshot {
            waitUntil = 0L
            unlocked = true
            items = loaded
        }
        return true
    }

    private fun pinKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(PIN_KEY, null) as? SecretKey)?.let { return it }
        val secure = ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(PIN_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // Only meaningful with a secure lock screen; without one the key would be unusable after a reboot.
                .setUnlockedDeviceRequired(secure)
                .build(),
        )
        return gen.generateKey()
    }

    // --- lock lifecycle ----------------------------------------------------------------------------------------

    fun lock() {
        synchronized(lockObj) {
            mk?.fill(0)
            mk = null
            holds = 0
            holdDeadlineElapsed = 0L
        }
        Snapshot.withMutableSnapshot {
            unlocked = false
            items = emptyList()
        }
        thumbs.evictAll()
        shareDir.deleteRecursively()
    }

    fun onAppBackground() {
        val interactive = ctx.getSystemService(PowerManager::class.java).isInteractive
        val keepOpen = synchronized(lockObj) {
            holds > 0 && interactive && SystemClock.elapsedRealtime() < holdDeadlineElapsed
        }
        if (keepOpen) return
        lock()
    }

    fun onAppForeground() {
        val expired = synchronized(lockObj) {
            holds > 0 && SystemClock.elapsedRealtime() >= holdDeadlineElapsed
        }
        if (expired) lock()
    }

    /** Call around activities the vault itself launches (SAF picker, share sheet). Bounded to [HOLD_MAX_MS]. */
    fun hold() = synchronized(lockObj) {
        holds++
        holdDeadlineElapsed = SystemClock.elapsedRealtime() + HOLD_MAX_MS
    }

    fun release() = synchronized(lockObj) {
        if (holds > 0) holds--
        if (holds == 0) holdDeadlineElapsed = 0L
    }

    // --- items -------------------------------------------------------------------------------------------------

    private fun copyKey(): ByteArray = synchronized(lockObj) { mk?.copyOf() ?: throw IllegalStateException("locked") }
    private fun copyKeyOrNull(): ByteArray? = synchronized(lockObj) { mk?.copyOf() }
    private fun content(id: String) = File(dir, "$id.bin")
    private fun metaFile(id: String) = File(dir, "$id.meta")
    private fun thumbFile(id: String) = File(dir, "$id.thumb")

    private fun readItemsWithKey(k: ByteArray): List<VaultItem> =
        (dir.listFiles { f -> f.name.endsWith(".meta") } ?: emptyArray()).mapNotNull { f ->
            val id = f.name.removeSuffix(".meta")
            runCatching { VaultItem(id, VaultMeta.parse(VaultCrypto.open(k, f.readBytes(), aad(id, "meta")))) }.getOrNull()
        }.sortedByDescending { it.meta.taken }

    val totalSize get() = items.sumOf { it.meta.size }

    /** Items added since the last .ngv export. */
    val notBackedUp: Int
        get() {
            val done = synchronized(lockObj) {
                state.optJSONArray("exported")?.let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } } ?: emptySet()
            }
            return items.count { it.id !in done }
        }

    fun reader(id: String): ItemFile.Reader {
        val k = copyKey()
        return try {
            ItemFile.Reader(content(id), k)
        } finally {
            k.fill(0)
        }
    }

    fun cachedThumbnail(id: String): Bitmap? = thumbs.get(id)

    fun thumbnail(id: String): Bitmap? {
        thumbs.get(id)?.let { return it }
        val k = copyKeyOrNull() ?: return null
        try {
            val f = thumbFile(id)
            if (!f.exists()) return null
            val b = runCatching { VaultCrypto.open(k, f.readBytes(), aad(id, "thumb")) }.getOrNull() ?: return null
            return BitmapFactory.decodeByteArray(b, 0, b.size)?.also { thumbs.put(id, it) }
        } finally {
            k.fill(0)
        }
    }

    /**
     * Encrypts one gallery item: temp file → fsync → decrypt and compare SHA-256 → rename into place.
     * The original is untouched; the caller deletes it after all items succeed.
     */
    suspend fun add(cr: ContentResolver, item: MediaItem): VaultItem = withContext(Dispatchers.IO) {
        val k = copyKey()
        val id = newId()
        val tmp = File(dir, "$id.tmp")
        try {
            val written = (cr.openInputStream(item.uri) ?: error("cannot open ${item.name}")).use { ItemFile.write(it, tmp, k) }
            ensureActive()
            val check = VaultCrypto.sha256()
            ItemFile.Reader(tmp, k).use { r ->
                r.stream().use { s ->
                    val buf = ByteArray(ItemFile.CHUNK)
                    while (true) { val n = s.read(buf); if (n < 0) break; check.update(buf, 0, n) }
                }
            }
            if (!check.digest().contentEquals(written.sha256)) error("verify failed")
            val thumb = runCatching {
                val bmp = cr.loadThumbnail(item.uri, Size(512, 512), null)
                try {
                    ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                } finally {
                    bmp.recycle()
                }
            }.getOrDefault(ByteArray(0))
            val meta = VaultMeta(
                item.name, item.mime, item.taken, written.length, item.width, item.height, item.durationMs, item.path,
                hex(written.sha256), System.currentTimeMillis(),
            )
            storeWithKey(k, id, meta, thumb)
            if (!tmp.renameTo(content(id))) error("rename failed")
            val added = VaultItem(id, meta)
            withContext(Dispatchers.Main) {
                if (unlocked) items = (items + added).sortedByDescending { it.meta.taken }
            }
            added
        } catch (e: Throwable) {
            tmp.delete(); metaFile(id).delete(); thumbFile(id).delete()
            throw e
        } finally {
            k.fill(0)
        }
    }

    private fun storeWithKey(k: ByteArray, id: String, meta: VaultMeta, thumb: ByteArray) {
        metaFile(id).writeBytes(VaultCrypto.seal(k, meta.json(), aad(id, "meta")))
        if (thumb.isNotEmpty()) thumbFile(id).writeBytes(VaultCrypto.seal(k, thumb, aad(id, "thumb")))
    }

    fun delete(id: String) {
        content(id).delete(); metaFile(id).delete(); thumbFile(id).delete()
        thumbs.remove(id)
        Snapshot.withMutableSnapshot { items = items.filter { it.id != id } }
    }

    /** Decrypts back into MediaStore (original folder when it is a standard media folder), then deletes the vault copy. */
    suspend fun moveOut(cr: ContentResolver, v: VaultItem): Uri = withContext(Dispatchers.IO) {
        val m = v.meta
        val path = safeRelativePath(m.path)
        val collection = if (m.video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeFileName(m.name, "${v.id}.bin"))
            put(MediaStore.MediaColumns.MIME_TYPE, m.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            // No DATE_TAKEN: MediaStore derives it from EXIF on publish and ignores app values.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(collection, values) ?: error("insert failed")
        try {
            reader(v.id).use { r -> cr.openOutputStream(uri)!!.use { out -> r.stream().copyTo(out, ItemFile.CHUNK) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            cr.delete(uri, null, null)
            throw e
        }
        withContext(Dispatchers.Main) { delete(v.id) }
        uri
    }

    /** Plaintext copy for sharing; removed on lock and on the next vault entry. */
    suspend fun decryptForShare(v: VaultItem): File = withContext(Dispatchers.IO) {
        val d = File(shareDir, v.id).apply { mkdirs() }
        val f = File(d, safeFileName(v.meta.name, "${v.id}.bin"))
        reader(v.id).use { r -> f.outputStream().use { r.stream().copyTo(it, ItemFile.CHUNK) } }
        f
    }

    fun clearShared() = shareDir.deleteRecursively()

    // --- backup ------------------------------------------------------------------------------------------------

    suspend fun exportBackup(out: OutputStream, password: CharArray, onBytes: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val k = copyKey()
        try {
            val list = withContext(Dispatchers.Main) { items }
            val job = coroutineContext.job
            val entries = list.map { v ->
                val thumb = thumbFile(v.id).takeIf { it.exists() }?.let { VaultCrypto.open(k, it.readBytes(), aad(v.id, "thumb")) } ?: ByteArray(0)
                Backup.Entry(v.meta.json(), thumb, v.meta.size) {
                    val r = ItemFile.Reader(content(v.id), k)
                    object : java.io.FilterInputStream(r.stream()) {
                        // Backup.write is blocking; this is where a cancelled export stops.
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (!job.isActive) throw java.io.InterruptedIOException("cancelled")
                            return super.read(b, off, len)
                        }
                        override fun close() = r.close()
                    }
                }
            }
            Backup.write(out, password, entries, onBytes = onBytes)
            val now = System.currentTimeMillis()
            synchronized(lockObj) {
                state.put("lastExport", now).put("exported", JSONArray(list.map { it.id }))
                saveLocked()
            }
            withContext(Dispatchers.Main) { lastExport = now }
        } finally {
            k.fill(0)
        }
    }

    /** Returns (added, skipped duplicates). Throws Backup.WrongPassword. */
    suspend fun importBackup(input: InputStream, password: CharArray, onBytes: (Long) -> Unit): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val k = copyKey()
        try {
            val known = withContext(Dispatchers.Main) { items.mapTo(HashSet()) { it.meta.sha256 } }
            var added = 0
            var skipped = 0
            var bytes = 0L
            Backup.Reader(input, password).use { r ->
                while (true) {
                    ensureActive()
                    val e = r.next() ?: break
                    val meta = VaultMeta.parse(e.meta)
                    if (meta.sha256 in known) { skipped++; bytes += e.length; onBytes(bytes); continue }
                    val id = newId()
                    val tmp = File(dir, "$id.tmp")
                    try {
                        val counting = object : java.io.FilterInputStream(e.content) {
                            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) { bytes += it; onBytes(bytes) } }
                        }
                        val w = ItemFile.write(counting, tmp, k)
                        if (hex(w.sha256) != meta.sha256) error("checksum mismatch: ${meta.name}")
                        val storedMeta = meta.copy(added = System.currentTimeMillis())
                        storeWithKey(k, id, storedMeta, e.thumb)
                        if (!tmp.renameTo(content(id))) error("rename failed")
                        known += storedMeta.sha256
                        added++
                        synchronized(lockObj) {
                            state.put("exported", (state.optJSONArray("exported") ?: JSONArray()).put(id))
                            saveLocked()
                        }
                        withContext(Dispatchers.Main) {
                            if (unlocked) items = (items + VaultItem(id, storedMeta)).sortedByDescending { it.meta.taken }
                        }
                    } catch (t: Throwable) {
                        tmp.delete(); metaFile(id).delete(); thumbFile(id).delete()
                        throw t
                    }
                }
            }
            added to skipped
        } finally {
            k.fill(0)
        }
    }

    private fun saveLocked() {
        val tmp = File(stateFile.path + ".tmp")
        tmp.outputStream().use { out ->
            out.write(state.toString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        check(tmp.renameTo(stateFile)) { "Could not save vault state" }
    }

    companion object {
        const val PIN_ITERATIONS = 200_000
        private const val HOLD_MAX_MS = 2 * 60_000L
        private const val PIN_KEY = "ngallery_vault_pin"
        private const val BIO_KEY = "ngallery_vault_bio"
        private val STANDARD_ROOTS = setOf("DCIM", "Pictures", "Movies")

        private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
        private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        private fun aad(id: String, kind: String) = "$id:$kind".toByteArray()
        private fun newId() = hex(VaultCrypto.random(12))

        internal fun safeFileName(name: String, fallback: String): String {
            val cleaned = name.replace('/', '_').replace('\\', '_').replace("\u0000", "").trim()
            return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") fallback else cleaned
        }

        internal fun safeRelativePath(path: String): String {
            val cleaned = path.replace('\\', '/').trim()
            if (cleaned.isEmpty() || cleaned.any { it.code < 0x20 }) return "Pictures/nGallery/"
            val segments = cleaned.split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty() || segments[0] !in STANDARD_ROOTS || segments.any { it == "." || it == ".." }) {
                return "Pictures/nGallery/"
            }
            return segments.joinToString("/", postfix = "/")
        }
    }
}
