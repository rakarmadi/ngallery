package dev.raka.ngallery.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.Thumbs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private const val TILE = 512 // full-res pixels per tile side
private const val TILE_CACHE_BYTES = 24 * 1024 * 1024

/** Zoom/pan state of one photo page. Content coords = full-res pixels in display orientation. */
class ZoomState internal constructor(
    fullW: Int,
    fullH: Int,
    val rot: Int, // EXIF degrees CW already applied by the base decode; region decode must apply it manually
    private val scope: CoroutineScope,
) {
    var fullW by mutableIntStateOf(fullW)
    var fullH by mutableIntStateOf(fullH)
    var view by mutableStateOf(IntSize.Zero)
    var zoom by mutableFloatStateOf(1f) // 1 = fit
    var offset by mutableStateOf(Offset.Zero) // screen px
    var base by mutableStateOf<Bitmap?>(null)

    val isZoomed get() = zoom > 1.02f

    /** Screen px per full-res px at zoom 1 (image fit into the view). */
    fun fitScale(): Float {
        if (view.width <= 0 || view.height <= 0 || fullW <= 0 || fullH <= 0) return 0f
        return min(view.width / fullW.toFloat(), view.height / fullH.toFloat())
    }

    fun oneToOne(): Float = fitScale().takeIf { it > 0 }?.let { 1f / it } ?: 3f
    fun maxZoom(): Float = max(4f, oneToOne() * 2)

    /** Zoom beyond which the base bitmap is upscaled and tiles take over. */
    fun baseCoverZoom(): Float {
        val b = base ?: return Float.MAX_VALUE
        val k = fitScale()
        if (k <= 0f) return Float.MAX_VALUE
        return b.width / (fullW * k)
    }

    private fun center() = Offset(view.width / 2f, view.height / 2f)

    private fun clampOffset(o: Offset, z: Float): Offset {
        val k = fitScale() * z
        val mx = max(0f, (fullW * k - view.width) / 2f)
        val my = max(0f, (fullH * k - view.height) / 2f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    fun pinch(factor: Float, pan: Offset, centroid: Offset) {
        val k = fitScale()
        if (k <= 0f) return
        val oldK = zoom * k
        val newZoom = (zoom * factor).coerceIn(1f, maxZoom())
        val newK = newZoom * k
        val c = center()
        val o = centroid - c - (centroid - c - offset) * (newK / oldK) + pan
        zoom = newZoom
        offset = clampOffset(o, newZoom)
    }

    /** Pan by [drag]; returns the part that could not be consumed (at an edge → pager may take it). */
    fun pan(drag: Offset): Offset {
        if (!isZoomed) return drag
        val clamped = clampOffset(offset + drag, zoom)
        val used = clamped - offset
        offset = clamped
        return drag - used
    }

    fun fling(v: Velocity) {
        if (!isZoomed) return
        scope.launch {
            val decay = exponentialDecay<Float>()
            val k = fitScale() * zoom
            val mx = max(0f, (fullW * k - view.width) / 2f)
            val my = max(0f, (fullH * k - view.height) / 2f)
            val tx = decay.calculateTargetValue(offset.x, v.x).coerceIn(-mx, mx)
            val ty = decay.calculateTargetValue(offset.y, v.y).coerceIn(-my, my)
            coroutineScope {
                launch {
                    val a = Animatable(offset.x)
                    a.animateTo(tx, spring(), initialVelocity = v.x) { offset = Offset(value, offset.y) }
                }
                launch {
                    val a = Animatable(offset.y)
                    a.animateTo(ty, spring(), initialVelocity = v.y) { offset = Offset(offset.x, value) }
                }
            }
        }
    }

    fun doubleTap(focal: Offset) {
        scope.launch {
            val target = if (isZoomed) 1f else min(maxZoom(), max(3f, oneToOne()))
            animateZoom(target, focal)
        }
    }

    /** Keyboard +/- zoom around the view center. */
    fun keyboardZoom(factor: Float) {
        scope.launch { animateZoom((zoom * factor).coerceIn(1f, maxZoom()), center()) }
    }

    private suspend fun animateZoom(target: Float, focal: Offset) {
        val k = fitScale()
        if (k <= 0f) return
        val startZoom = zoom
        val startOffset = offset
        val oldK = startZoom * k
        val c = center()
        Animatable(0f).animateTo(1f, tween(250)) {
            val z = startZoom + (target - startZoom) * value
            val o = focal - c - (focal - c - startOffset) * (z * k / oldK)
            zoom = z
            offset = clampOffset(o, z)
        }
        if (target == 1f) {
            zoom = 1f
            offset = Offset.Zero
        }
    }
}

@Composable
fun rememberZoomState(item: MediaItem, scope: CoroutineScope = rememberCoroutineScope()): ZoomState {
    val rot = ((item.orientation % 360) + 360) % 360
    val swapped = rot == 90 || rot == 270
    return remember(item.id) {
        ZoomState(if (swapped) item.height else item.width, if (swapped) item.width else item.height, rot, scope)
    }
}

private data class TileSpec(val key: String, val stored: Rect, val display: RectF, val sample: Int)

private class RegionDecoder(val decoder: BitmapRegionDecoder, private val onClose: () -> Unit) {
    private val scope = CoroutineScope(Dispatchers.IO + Job())

    fun decode(rect: Rect, sample: Int, rot: Int): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val b = synchronized(decoder) { if (decoder.isRecycled) null else decoder.decodeRegion(rect, opts) } ?: return null
        if (rot == 0) b
        else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
    }.getOrNull()

    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    fun close() {
        scope.cancel()
        runCatching { decoder.recycle() }
        onClose()
    }

    companion object {
        /** Null when the format has no region decode (DNG, some HEIC). */
        fun open(cr: ContentResolver, item: MediaItem): RegionDecoder? = runCatching {
            val pfd = cr.openFileDescriptor(item.uri, "r") ?: return null
            try {
                val d = BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                RegionDecoder(d) { runCatching { pfd.close() } }
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }
        }.getOrNull()
    }
}

private class TileManager {
    val tick = mutableIntStateOf(0)
    private val cache = object : LruCache<String, Bitmap>(TILE_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val jobs = HashMap<String, Job>()

    fun get(key: String): Bitmap? = cache.get(key)

    /** Keeps [specs] decoding or decoded; cancels jobs that scrolled off-screen. */
    fun update(dec: RegionDecoder, specs: List<TileSpec>, rot: Int) {
        val needed = specs.mapTo(HashSet()) { it.key }
        val it = jobs.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in needed) {
                e.value.cancel()
                it.remove()
            }
        }
        for (sp in specs) {
            if (cache.get(sp.key) != null || jobs[sp.key]?.isActive == true) continue
            jobs[sp.key] = dec.launch {
                val b = dec.decode(sp.stored, sp.sample, rot)
                if (b != null && isActive) {
                    cache.put(sp.key, b)
                    tick.intValue++
                }
            }
        }
    }

    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }
}

// Displayed full-res rect ↔ stored-file rect (region decoder works in stored orientation).
private fun toStoredRect(r: RectF, rot: Int, sw: Int, sh: Int): RectF = when (rot) {
    90 -> RectF(r.top, sh - r.right, r.bottom, sh - r.left)
    180 -> RectF(sw - r.right, sh - r.bottom, sw - r.left, sh - r.top)
    270 -> RectF(sw - r.bottom, r.left, sw - r.top, r.right)
    else -> RectF(r)
}

private fun toDisplayRect(r: RectF, rot: Int, sw: Int, sh: Int): RectF = when (rot) {
    90 -> RectF(sh - r.bottom, r.left, sh - r.top, r.right)
    180 -> RectF(sw - r.right, sh - r.bottom, sw - r.left, sh - r.top)
    270 -> RectF(r.top, sw - r.right, r.bottom, sw - r.left)
    else -> RectF(r)
}

/** Tiles covering the visible region, in stored coords for decoding and display coords for drawing. */
private fun visibleTiles(st: ZoomState, sw: Int, sh: Int): List<TileSpec> {
    val k = st.zoom * st.fitScale()
    if (k <= 0f || st.view.width <= 0) return emptyList()
    val vis = visibleContentRect(st)
    if (vis.right <= vis.left || vis.bottom <= vis.top) return emptyList()
    var sample = 1
    while (sample * 2 <= (1f / k).toInt()) sample *= 2
    val step = TILE * sample // every tile bitmap is ~TILE px, whatever the sample
    val sr = toStoredRect(vis, st.rot, sw, sh)
    val out = ArrayList<TileSpec>()
    var ty = floor(sr.top / step).toInt() * step
    while (ty < sr.bottom) {
        var tx = floor(sr.left / step).toInt() * step
        while (tx < sr.right) {
            val rect = Rect(tx, ty, min(tx + step, sw), min(ty + step, sh))
            val disp = toDisplayRect(RectF(rect), st.rot, sw, sh)
            out += TileSpec("$sample:$tx:$ty", rect, disp, sample)
            tx += step
        }
        ty += step
    }
    return out
}

/** Visible region in displayed full-res coords (for the minimap viewport box). */
private fun visibleContentRect(st: ZoomState): RectF {
    val k = st.zoom * st.fitScale()
    if (k <= 0f) return RectF()
    val cx = st.view.width / 2f
    val cy = st.view.height / 2f
    return RectF(
        ((0f - cx - st.offset.x) / k + st.fullW / 2f).coerceIn(0f, st.fullW.toFloat()),
        ((0f - cy - st.offset.y) / k + st.fullH / 2f).coerceIn(0f, st.fullH.toFloat()),
        ((st.view.width - cx - st.offset.x) / k + st.fullW / 2f).coerceIn(0f, st.fullW.toFloat()),
        ((st.view.height - cy - st.offset.y) / k + st.fullH / 2f).coerceIn(0f, st.fullH.toFloat()),
    )
}

/**
 * Full-photo view: screen-sized ImageDecoder base + BitmapRegionDecoder tiles past base resolution.
 * Gestures: pinch around focal, double-tap fit↔1:1/3×, pan + fling, long-press = motion photo.
 */
@Composable
fun ZoomImage(
    item: MediaItem,
    modifier: Modifier = Modifier,
    zoomState: ZoomState = rememberZoomState(item),
    onTap: () -> Unit = {},
    onMotionHold: (Boolean) -> Unit = {},
    onDecoded: ((Bitmap) -> Unit)? = null,
) {
    val cr = LocalContext.current.contentResolver
    val topInsetPx = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onMotionHold)

    LaunchedEffect(item.id, zoomState.view) {
        if (zoomState.view.width > 0 && zoomState.base == null) {
            val bmp = decodeBase(cr, item, zoomState.view.width, zoomState.view.height)
            zoomState.base = bmp
            if (bmp != null) {
                if (zoomState.fullW <= 0) {
                    zoomState.fullW = bmp.width
                    zoomState.fullH = bmp.height
                }
                onDecoded?.invoke(bmp)
            }
        }
    }

    val decoder by produceState<RegionDecoder?>(null, item.id) {
        value = withContext(Dispatchers.IO) { RegionDecoder.open(cr, item) }
        awaitDispose { value?.close() }
    }

    val tiles = remember(item.id) { TileManager() }
    DisposableEffect(item.id) { onDispose { tiles.clear() } }

    val dec = decoder
    LaunchedEffect(dec) {
        if (dec != null) {
            // Region decoder reports stored dims; keep the displayed full-res dims exact.
            val sw = dec.decoder.width
            val sh = dec.decoder.height
            zoomState.fullW = if (zoomState.rot == 90 || zoomState.rot == 270) sh else sw
            zoomState.fullH = if (zoomState.rot == 90 || zoomState.rot == 270) sw else sh
            snapshotFlow { Triple(zoomState.zoom, zoomState.offset, zoomState.view) }
                .collect {
                    if (zoomState.base != null && zoomState.zoom > zoomState.baseCoverZoom() * 0.95f) {
                        tiles.update(dec, visibleTiles(zoomState, sw, sh), zoomState.rot)
                    } else {
                        tiles.update(dec, emptyList(), zoomState.rot)
                    }
                }
        }
    }

    if (zoomState.base == null) {
        // Placeholder while decoding (and fallback when ImageDecoder fails), fitted like the base.
        val thumb by produceState(Thumbs.cached(item, Thumbs.LARGE), item.id) {
            if (value == null) value = Thumbs.load(cr, item, Thumbs.LARGE)
        }
        thumb?.let { Image(it.asImageBitmap(), null, modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }

    Canvas(
        modifier
            .fillMaxSize()
            .onSizeChanged { zoomState.view = it }
            .pointerInput(item.id) { zoomGestures(zoomState, { tap() }, { hold(it) }) }
    ) {
        val bmp = zoomState.base ?: return@Canvas
        tiles.tick.intValue // subscribe for tile arrivals
        val k = zoomState.zoom * zoomState.fitScale()
        withTransform({
            translate(size.width / 2f + zoomState.offset.x, size.height / 2f + zoomState.offset.y)
            scale(k, k, Offset.Zero)
            translate(-zoomState.fullW / 2f, -zoomState.fullH / 2f)
        }) {
            drawImage(
                bmp.asImageBitmap(),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(zoomState.fullW, zoomState.fullH),
            )
            val d = decoder
            if (d != null && zoomState.zoom > zoomState.baseCoverZoom() * 0.95f) {
                for (sp in visibleTiles(zoomState, d.decoder.width, d.decoder.height)) {
                    tiles.get(sp.key)?.let { tb ->
                        drawImage(
                            tb.asImageBitmap(),
                            dstOffset = IntOffset(floor(sp.display.left).toInt(), floor(sp.display.top).toInt()),
                            dstSize = IntSize(ceil(sp.display.right).toInt() - floor(sp.display.left).toInt(), ceil(sp.display.bottom).toInt() - floor(sp.display.top).toInt()),
                        )
                    }
                }
            }
        }
        if (zoomState.isZoomed) drawMinimap(bmp, zoomState, topInsetPx)
    }
}

private fun DrawScope.drawMinimap(base: Bitmap, st: ZoomState, topInsetPx: Float) {
    if (st.fullW <= 0 || st.fullH <= 0) return
    val maxW = 84.dp.toPx()
    val maxH = min(140.dp.toPx(), size.height * 0.28f)
    if (maxH <= 0f) return
    val ratio = st.fullH.toFloat() / st.fullW.toFloat()
    val mw: Float
    val mh: Float
    if (maxW * ratio <= maxH) {
        mw = maxW
        mh = maxW * ratio
    } else {
        mh = maxH
        mw = maxH / ratio
    }
    val left = size.width - mw - 12.dp.toPx()
    val top = topInsetPx + 72.dp.toPx() // below status bar + viewer top bar
    val vis = visibleContentRect(st)
    drawImage(base.asImageBitmap(), dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize(mw.toInt().coerceAtLeast(1), mh.toInt().coerceAtLeast(1)), alpha = 0.85f)
    drawRect(Color.White, Offset(left, top), Size(mw, mh), style = Stroke(1.dp.toPx()))
    val vx = left + vis.left / st.fullW * mw
    val vy = top + vis.top / st.fullH * mh
    val vw = (vis.right - vis.left) / st.fullW * mw
    val vh = (vis.bottom - vis.top) / st.fullH * mh
    drawRect(Color.White, Offset(vx, vy), Size(vw, vh), style = Stroke(2.dp.toPx()))
}

private suspend fun decodeBase(cr: ContentResolver, item: MediaItem, targetW: Int, targetH: Int): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val src = ImageDecoder.createSource(cr, item.uri)
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                // Only fit-to-view resolution: tiles take over when zooming past it. Max of both
                // orientations because info.size may be pre-EXIF-rotation.
                val w = info.size.width.toFloat()
                val h = info.size.height.toFloat()
                val fit = max(min(targetW / w, targetH / h), min(targetW / h, targetH / w))
                var sample = 1
                while (1f / (sample * 2) >= fit) sample *= 2
                if (sample > 1) decoder.setTargetSampleSize(sample)
                // default allocator: keeps the Ultra HDR gainmap on API 34+
            }
        }.getOrNull()
    }

private enum class GestureMode { IDLE, PAN, PINCH, MOTION }

private suspend fun PointerInputScope.zoomGestures(st: ZoomState, onTap: () -> Unit, onMotionHold: (Boolean) -> Unit) {
    var lastTapTime = 0L
    var lastTapPos = Offset.Zero
    var tapJob: Job? = null
    val doubleTapSlop = 100.dp.toPx() // platform DOUBLE_TAP_SLOP
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var mode = GestureMode.IDLE
            var moved = false
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val longPress = launch {
                delay(viewConfiguration.longPressTimeoutMillis)
                if (!moved && mode == GestureMode.IDLE) {
                    mode = GestureMode.MOTION
                    onMotionHold(true)
                }
            }
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (mode != GestureMode.MOTION && event.changes.count { it.pressed } >= 2) {
                        longPress.cancel()
                        moved = true
                        mode = GestureMode.PINCH
                        val z = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (z != 1f || pan != Offset.Zero) {
                            st.pinch(z, pan, event.calculateCentroid())
                            event.changes.forEach { it.consume() }
                        }
                        continue
                    }
                    val c = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                    if (!c.pressed) {
                        if (mode == GestureMode.PAN) st.fling(tracker.calculateVelocity())
                        if (mode == GestureMode.IDLE && !moved) {
                            val now = c.uptimeMillis
                            val isDouble = now - lastTapTime < viewConfiguration.doubleTapTimeoutMillis &&
                                (c.position - lastTapPos).getDistance() < doubleTapSlop
                            if (isDouble) {
                                lastTapTime = 0
                                tapJob?.cancel()
                                st.doubleTap(c.position)
                            } else {
                                lastTapTime = now
                                lastTapPos = c.position
                                tapJob = launch {
                                    delay(viewConfiguration.doubleTapTimeoutMillis)
                                    onTap()
                                }
                            }
                        }
                        break
                    }
                    // Holding a motion photo: keep the pager and swipe-to-close out of it.
                    if (mode == GestureMode.MOTION) {
                        c.consume()
                        continue
                    }
                    val drag = c.positionChange()
                    if (drag != Offset.Zero) {
                        tracker.addPosition(c.uptimeMillis, c.position)
                        if (!moved && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            longPress.cancel()
                            if (st.isZoomed) mode = GestureMode.PAN
                        }
                        if (mode == GestureMode.PAN) {
                            // Consume only what the pan used: at an edge the pager / swipe-to-close take over.
                            if (st.pan(drag) != drag) c.consume()
                        }
                    }
                }
            } finally {
                longPress.cancel()
                if (mode == GestureMode.MOTION) onMotionHold(false)
            }
        }
    }
}
