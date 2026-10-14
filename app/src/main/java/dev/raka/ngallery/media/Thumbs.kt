package dev.raka.ngallery.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Grid thumbnails from the system thumbnail cache (ContentResolver.loadThumbnail): no full decode, no own disk cache.
 * Two sizes only, so the cache does not hold the same photo at many sizes.
 */
object Thumbs {
    const val SMALL = 256 // grids with 4+ columns
    const val LARGE = 512 // 2-3 columns, album covers, filmstrip

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun cached(item: MediaItem, px: Int): Bitmap? = cache.get(key(item, px))

    suspend fun load(cr: ContentResolver, item: MediaItem, px: Int): Bitmap? {
        val k = key(item, px)
        cache.get(k)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { cr.loadThumbnail(item.uri, Size(px, px), null) }.getOrNull()?.also { cache.put(k, it) }
        }
    }

    // taken + size in the key: an edited file keeps its id but gets a new thumbnail.
    private fun key(item: MediaItem, px: Int) = "${item.id}:${item.size}:$px"

    fun bucket(px: Int) = if (px <= SMALL) SMALL else LARGE
}

/** Center-cropped thumbnail. [px] = rendered size in pixels; rounded to one of the two cache sizes. */
@Composable
fun Thumb(item: MediaItem, px: Int, modifier: Modifier = Modifier) {
    val size = Thumbs.bucket(px)
    val cr = LocalContext.current.contentResolver
    // Keyed on the whole item: a load that failed (e.g. file still pending) retries when MediaStore updates the row.
    val bmp by produceState(Thumbs.cached(item, size), item, size) {
        if (value == null) value = Thumbs.load(cr, item, size)
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh))
    }
}
