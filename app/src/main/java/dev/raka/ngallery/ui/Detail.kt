package dev.raka.ngallery.ui

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.MotionPhoto
import dev.raka.ngallery.media.Places
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private class Detail(val rows: List<Pair<String, String>>, val latLon: Pair<Double, Double>?, val canStripGps: Boolean)

/** Screen 5: EXIF / video info, "Hapus data lokasi" (JPEG with GPS), "Buka di peta". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailSheet(s: AppState, item: MediaItem, onDismiss: () -> Unit) {
    val cr = s.activity.contentResolver
    var reload by remember { mutableIntStateOf(0) }
    val detail by produceState<Detail?>(null, item.id, reload) { value = loadDetail(cr, item) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("Detail", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
            Text(
                item.name,
                Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val d = detail
            if (d == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
                return@Column
            }
            d.rows.forEach { (label, value) ->
                Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Text(label, Modifier.width(104.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            val latLon = d.latLon ?: return@Column
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (d.canStripGps) TextButton(onClick = { stripLocation(s, item) { reload++ } }) { Text("Hapus data lokasi") }
                FilledTonalButton(onClick = { openMap(s, latLon) }) { Text("Buka di peta") }
            }
        }
    }
}

/** Label → value rows for [item]: Tanggal, Ukuran, Format, Kamera, Eksposur, Durasi, Lokasi, Path (unknown ones left out). */
internal suspend fun detailRows(cr: ContentResolver, item: MediaItem): List<Pair<String, String>> = loadDetail(cr, item).rows

/** "4K · HEVC · HDR10". [transfer] uses MediaFormat.COLOR_TRANSFER_* (media3 C.COLOR_TRANSFER_* has the same values). */
internal fun videoLabel(w: Int, h: Int, mime: String?, transfer: Int): String =
    listOfNotNull(resolution(w, h), codecName(mime), hdrName(transfer)).joinToString(" · ")

private suspend fun loadDetail(cr: ContentResolver, item: MediaItem): Detail = withContext(Dispatchers.IO) {
    val rows = ArrayList<Pair<String, String>>()
    rows += "Tanggal" to "${Fmt.dayFull(item.taken)}, ${Fmt.time(item.taken)}"
    val latLon: Pair<Double, Double>?
    var strip = false
    if (item.video) {
        val v = videoInfo(cr, item)
        rows += "Ukuran" to listOfNotNull(dims(v.w, v.h, megapixels = false), Fmt.size(item.size)).joinToString(" · ")
        rows += "Format" to listOfNotNull(formatName(item.mime), codecName(v.mime), hdrName(v.transfer), v.fps?.let { "$it fps" }).joinToString(" · ")
        if (v.durationMs > 0) rows += "Durasi" to Fmt.duration(v.durationMs)
        latLon = v.latLon
    } else {
        val exif = readExif(cr, item.uri)
        val swap = item.orientation % 180 != 0
        val w = if (swap) item.height else item.width
        val h = if (swap) item.width else item.height
        rows += "Ukuran" to listOfNotNull(dims(w, h, megapixels = true), Fmt.size(item.size)).joinToString(" · ")
        rows += "Format" to listOfNotNull(
            formatName(item.mime),
            "Ultra HDR (gainmap)".takeIf { item.mime in GAINMAP_MIMES && hasGainmap(cr, item.uri) },
            "Motion Photo".takeIf { MotionPhoto.isMotion(cr, item) },
        ).joinToString(" · ")
        if (exif != null) {
            camera(exif)?.let { rows += "Kamera" to it }
            exposure(exif)?.let { rows += "Eksposur" to it }
        }
        latLon = exif?.let { e ->
            val f = FloatArray(2)
            if (e.getLatLong(f) && !(f[0] == 0f && f[1] == 0f)) f[0].toDouble() to f[1].toDouble() else null
        }
        strip = latLon != null && item.mime == "image/jpeg"
    }
    latLon?.let { (lat, lon) ->
        rows += "Lokasi" to String.format(Locale.ROOT, "%.4f, %.4f", lat, lon) + (Places.place(item)?.let { " · $it" } ?: "")
    }
    item.path.trimEnd('/').takeIf { it.isNotEmpty() }?.let { rows += "Path" to it }
    Detail(rows, latLon, strip)
}

private val GAINMAP_MIMES = setOf("image/jpeg", "image/heic", "image/heif", "image/avif")

/** Original file first: without it MediaStore redacts GPS (needs ACCESS_MEDIA_LOCATION). */
private fun openOriginal(cr: ContentResolver, uri: Uri) =
    runCatching { cr.openFileDescriptor(MediaStore.setRequireOriginal(uri), "r") }.getOrNull()
        ?: runCatching { cr.openFileDescriptor(uri, "r") }.getOrNull()

private fun readExif(cr: ContentResolver, uri: Uri): ExifInterface? =
    runCatching { openOriginal(cr, uri)?.use { ExifInterface(it.fileDescriptor) } }.getOrNull()

/** Small decode just to see whether the platform found a gainmap (API 34+). */
private fun hasGainmap(cr: ContentResolver, uri: Uri): Boolean {
    if (Build.VERSION.SDK_INT < 34) return false
    return runCatching {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, uri)) { d, info, _ ->
            d.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 256))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        b.hasGainmap().also { b.recycle() }
    }.getOrDefault(false)
}

private fun dims(w: Int, h: Int, megapixels: Boolean): String? {
    if (w <= 0 || h <= 0) return null
    val mp = w.toLong() * h / 1_000_000.0
    return "${Fmt.count(w)} × ${Fmt.count(h)}" + if (megapixels && mp >= 1) " (${mp.roundToInt()} MP)" else ""
}

private fun formatName(mime: String): String = when (mime) {
    "image/jpeg" -> "JPEG"
    "image/heic", "image/heif" -> "HEIC"
    "image/png" -> "PNG"
    "image/webp" -> "WebP"
    "image/gif" -> "GIF"
    "image/avif" -> "AVIF"
    "image/x-adobe-dng" -> "DNG (RAW)"
    "video/mp4" -> "MP4"
    "video/quicktime" -> "MOV"
    "video/x-matroska" -> "MKV"
    "video/webm" -> "WebM"
    "video/3gpp" -> "3GP"
    else -> mime.substringAfter('/').uppercase(Locale.ROOT)
}

private fun codecName(mime: String?): String? = when (mime) {
    null -> null
    "video/hevc" -> "HEVC"
    "video/avc" -> "H.264"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp9" -> "VP9"
    "video/x-vnd.on2.vp8" -> "VP8"
    "video/dolby-vision" -> "Dolby Vision"
    "video/mp4v-es" -> "MPEG-4"
    else -> mime.substringAfter('/').uppercase(Locale.ROOT)
}

private fun hdrName(transfer: Int): String? = when (transfer) {
    MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10"
    MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
    else -> null
}

private fun resolution(w: Int, h: Int): String? {
    val long = maxOf(w, h)
    val short = minOf(w, h)
    return when {
        short <= 0 -> null
        long >= 7680 -> "8K"
        long >= 3840 -> "4K"
        else -> "${short}p"
    }
}

private fun camera(e: ExifInterface): String? {
    val make = e.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() }
    val model = e.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() } ?: return make
    if (make == null || model.startsWith(make.substringBefore(' '), ignoreCase = true)) return model
    return "${make.replaceFirstChar { it.titlecase(Fmt.ID) }} $model"
}

/** "f/1.7 · 1/240 s · ISO 50 · 6,3 mm" */
private fun exposure(e: ExifInterface): String? {
    fun one(v: Double, locale: Locale) = String.format(locale, "%.1f", v).removeSuffix(".0").removeSuffix(",0")
    return listOfNotNull(
        e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { "f/" + one(it, Locale.ROOT) },
        e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it >= 1e-6 }?.let {
            if (it >= 1) "${one(it, Fmt.ID)} s" else "1/${(1 / it).roundToInt()} s"
        },
        e.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0).takeIf { it > 0 }?.let { "ISO $it" },
        e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { "${one(it, Fmt.ID)} mm" },
    ).joinToString(" · ").takeIf { it.isNotEmpty() }
}

private class VideoInfo(val w: Int, val h: Int, val durationMs: Long, val mime: String?, val transfer: Int, val fps: Int?, val latLon: Pair<Double, Double>?)

private fun videoInfo(cr: ContentResolver, item: MediaItem): VideoInfo {
    var w = item.width
    var h = item.height
    var duration = item.durationMs
    var latLon: Pair<Double, Double>? = null
    var mime: String? = null
    var transfer = 0
    var fps: Int? = null
    openOriginal(cr, item.uri)?.use { pfd ->
        runCatching {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(pfd.fileDescriptor)
                val rw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val rh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rw != null && rh != null) {
                    w = if (rot % 180 != 0) rh else rw
                    h = if (rot % 180 != 0) rw else rh
                }
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { duration = it }
                latLon = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let(::iso6709)
            }
        }
        runCatching {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(pfd.fileDescriptor)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (!m.startsWith("video/")) continue
                    mime = m
                    transfer = f.int(MediaFormat.KEY_COLOR_TRANSFER) ?: 0
                    fps = f.int(MediaFormat.KEY_FRAME_RATE)
                    break
                }
            } finally {
                ex.release()
            }
        }
    }
    return VideoInfo(w, h, duration, mime, transfer, fps, latLon)
}

/** Frame rate and friends come as int or float depending on the extractor. */
private fun MediaFormat.int(key: String): Int? = when (if (containsKey(key)) getValueTypeForKey(key) else MediaFormat.TYPE_NULL) {
    MediaFormat.TYPE_INTEGER -> getInteger(key)
    MediaFormat.TYPE_FLOAT -> getFloat(key).roundToInt()
    MediaFormat.TYPE_LONG -> getLong(key).toInt()
    else -> null
}

/** ISO 6709 from MediaMetadataRetriever: "+37.4219-122.0840/". */
private fun iso6709(s: String): Pair<Double, Double>? {
    val m = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""").find(s) ?: return null
    val lat = m.groupValues[1].toDoubleOrNull() ?: return null
    val lon = m.groupValues[2].toDoubleOrNull() ?: return null
    return if (lat == 0.0 && lon == 0.0) null else lat to lon
}

private fun openMap(s: AppState, latLon: Pair<Double, Double>) {
    val geo = String.format(Locale.ROOT, "%.6f,%.6f", latLon.first, latLon.second)
    try {
        s.activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$geo?q=$geo")))
    } catch (e: ActivityNotFoundException) {
        s.snack("Tidak ada aplikasi peta")
    }
}

private fun stripLocation(s: AppState, item: MediaItem, done: () -> Unit) {
    s.scope.launch {
        val ok = runCatching { s.request(s.repo.writeRequest(listOf(item.uri))) }.getOrDefault(false)
        if (!ok) return@launch
        val motion = runCatching { MotionPhoto.isMotion(s.activity.contentResolver, item) }.getOrDefault(false)
        if (withContext(Dispatchers.IO) { stripGps(s.activity.contentResolver, item.uri, preserveTail = motion) }) {
            Places.invalidate(item.id)
            s.snack("Data lokasi dihapus")
            done()
        } else {
            s.snack("Gagal menghapus data lokasi")
        }
    }
}

private val GPS_TAGS = arrayOf(
    ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE,
    ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS, ExifInterface.TAG_GPS_MEASURE_MODE,
    ExifInterface.TAG_GPS_DOP, ExifInterface.TAG_GPS_SPEED_REF, ExifInterface.TAG_GPS_SPEED,
    ExifInterface.TAG_GPS_TRACK_REF, ExifInterface.TAG_GPS_TRACK, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
    ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
    ExifInterface.TAG_GPS_DEST_LATITUDE, ExifInterface.TAG_GPS_DEST_LONGITUDE_REF, ExifInterface.TAG_GPS_DEST_LONGITUDE,
    ExifInterface.TAG_GPS_DEST_BEARING_REF, ExifInterface.TAG_GPS_DEST_BEARING, ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
    ExifInterface.TAG_GPS_DEST_DISTANCE, ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION,
    ExifInterface.TAG_GPS_DIFFERENTIAL,
)

/** Rewrites the EXIF of a JPEG in place without GPS. Needs a granted writeRequest. */
private fun stripGps(cr: ContentResolver, uri: Uri, preserveTail: Boolean): Boolean = runCatching {
    cr.openFileDescriptor(uri, "rw")?.use { pfd ->
        val fd = pfd.fileDescriptor
        val oldSize = Os.fstat(fd).st_size
        val exif = ExifInterface(fd)
        GPS_TAGS.forEach { exif.setAttribute(it, null) }
        exif.saveAttributes()
        // saveAttributes leaves the FD at the end of the new data but does not truncate. Skip truncation on
        // Motion Photos so an embedded MP4 trailer is never accidentally cut off.
        if (!preserveTail) {
            val end = Os.lseek(fd, 0, OsConstants.SEEK_CUR)
            if (end in (oldSize / 2) until oldSize) Os.ftruncate(fd, end)
        }
        true
    } ?: false
}.getOrDefault(false)
