package dev.raka.ngallery.media

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.media.ExifInterface
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * City names from photo GPS (EXIF) for search. Indexed lazily in the background.
 * Persisted in filesDir: places.txt = "id|size|place" ("none" without GPS; size detects edits),
 * geocode.txt = grid cells of 0.05° → name, so the Geocoder is hit at most once per cell.
 */
object Places {
    private val byId = HashMap<Long, String>()
    private val geo = HashMap<String, String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loaded = false
    private var running = false
    private var pending: Pair<Context, List<MediaItem>>? = null
    private var resetAfterRun = false

    private val _version = MutableStateFlow(0)
    /** Bumped when new places arrive; collectors re-filter. */
    val version: StateFlow<Int> = _version

    private val _progress = MutableStateFlow<Pair<Int, Int>?>(null)
    /** (done, total) while indexing; null when idle. */
    val progress: StateFlow<Pair<Int, Int>?> = _progress

    /** Place name for [item], null when unknown / no GPS. */
    @Synchronized
    fun place(item: MediaItem): String? {
        val v = byId[item.id] ?: return null
        if (v.substringBefore('|').toLongOrNull() != item.size) return null
        return v.substringAfter('|').takeIf { it != "none" }
    }

    fun ensureIndexing(ctx: Context, items: List<MediaItem>) {
        synchronized(this) {
            if (running) { pending = ctx.applicationContext to items; return }
            running = true
        }
        scope.launch {
            try {
                load(ctx)
                val todo = items.filter { !it.video && stale(it) }
                val total = todo.size
                todo.forEachIndexed { i, item ->
                    _progress.value = i to total
                    indexOne(ctx, item)
                    if (i % 20 == 19) { _version.value++; save(ctx) }
                }
                _version.value++
                save(ctx)
            } finally {
                _progress.value = null
                val next = synchronized(this) {
                    running = false
                    if (resetAfterRun) { resetAfterRun = false; reset() }
                    pending.also { pending = null }
                }
                next?.let { (context, media) -> ensureIndexing(context, media) }
            }
        }
    }

    private fun stale(item: MediaItem): Boolean {
        val v = synchronized(this) { byId[item.id] } ?: return true
        return v.substringBefore('|').toLongOrNull() != item.size
    }

    private suspend fun indexOne(ctx: Context, item: MediaItem) {
        val result = runCatching {
            val stream = ctx.contentResolver.openInputStream(MediaStore.setRequireOriginal(item.uri))
                ?: error("Cannot open media")
            stream.use { s ->
                val f = FloatArray(2)
                if (ExifInterface(s).getLatLong(f)) doubleArrayOf(f[0].toDouble(), f[1].toDouble()) else null
            }
        }
        if (result.isFailure) return // Retry on the next indexing pass, rather than caching an error as no GPS.
        val latLon = result.getOrNull()
        if (latLon == null || (latLon[0] == 0.0 && latLon[1] == 0.0)) {
            put(item, null)
            return
        }
        val key = gridKey(latLon[0], latLon[1])
        val name = synchronized(geo) { geo[key] }
            ?: geocode(ctx, latLon)?.also { n -> synchronized(geo) { geo[key] = n } }
        if (name != null) put(item, name) // Geocoder failures are retryable.
    }

    /** Removes one item's cached city (e.g. after stripping GPS from EXIF). */
    @Synchronized
    fun invalidate(itemId: Long) {
        if (byId.remove(itemId) != null) _version.value++
    }

    /** Clears cached results, for example after location permission changes. */
    @Synchronized
    fun reset() {
        if (running) resetAfterRun = true
        loaded = true // Do not reload the old on-disk cache after invalidating it.
        byId.clear()
        synchronized(geo) { geo.clear() }
        _version.value++
    }

    private fun gridKey(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.2f,%.2f", (lat * 20).roundToInt() / 20.0, (lon * 20).roundToInt() / 20.0)

    private suspend fun geocode(ctx: Context, latLon: DoubleArray): String? {
        if (!Geocoder.isPresent()) return null
        return runCatching {
            val g = Geocoder(ctx)
            val a: Address? = if (Build.VERSION.SDK_INT >= 33) {
                suspendCancellableCoroutine { cont ->
                    g.getFromLocation(latLon[0], latLon[1], 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: List<Address>) {
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }
                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }
            } else {
                @Suppress("DEPRECATION") g.getFromLocation(latLon[0], latLon[1], 1)?.firstOrNull()
            }
            a?.let { it.locality ?: it.subAdminArea ?: it.adminArea ?: it.featureName }
        }.getOrNull()?.replace(Regex("[|\\r\\n]+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
    }

    @Synchronized
    private fun put(item: MediaItem, place: String?) {
        byId[item.id] = "${item.size}|${place ?: "none"}"
    }

    private fun files(ctx: Context) = File(ctx.filesDir, "places.txt") to File(ctx.filesDir, "geocode.txt")

    @Synchronized
    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val (pf, gf) = files(ctx)
            if (pf.exists()) pf.forEachLine { line ->
                val p = line.split('|')
                if (p.size >= 3) byId[p[0].toLongOrNull() ?: return@forEachLine] = "${p[1]}|${p[2]}"
            }
            if (gf.exists()) gf.forEachLine { line ->
                val i = line.indexOf('|')
                if (i > 0) geo[line.substring(0, i)] = line.substring(i + 1)
            }
        }
    }

    @Synchronized
    private fun save(ctx: Context) {
        runCatching {
            val (pf, gf) = files(ctx)
            val pfTmp = File(pf.path + ".tmp")
            pfTmp.printWriter().use { w -> byId.forEach { (id, v) -> w.println("$id|$v") } }
            pfTmp.renameTo(pf)
            val gfTmp = File(gf.path + ".tmp")
            synchronized(geo) {
                gfTmp.printWriter().use { w -> geo.forEach { (k, v) -> w.println("$k|$v") } }
            }
            gfTmp.renameTo(gf)
        }
    }
}
