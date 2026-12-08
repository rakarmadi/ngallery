package dev.raka.ngallery.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Build
import android.view.KeyEvent
import android.view.Window
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HdrOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.compose.ContentFrame
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.ViewerRequest
import dev.raka.ngallery.media.ByteRangeDataSource
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.MotionPhoto
import dev.raka.ngallery.media.Thumb
import dev.raka.ngallery.media.Thumbs
import kotlinx.coroutines.launch
import androidx.media3.common.MediaItem as ExoMediaItem

/** Lets the activity-level key handler (viewerKey) reach the composed viewer and its video player. */
internal object ViewerController {
    var handler: ((KeyEvent) -> Boolean)? = null
    /** Set by VideoPlayer while it is on screen; sees both key down and up. */
    var playerKeys: ((KeyEvent) -> Boolean)? = null
}

/** DeX keyboard in the viewer. False = not consumed. */
fun viewerKey(s: AppState, e: KeyEvent): Boolean {
    ViewerController.playerKeys?.let { if (it(e)) return true }
    if (e.action != KeyEvent.ACTION_DOWN) return false
    ViewerController.handler?.let { return it(e) }
    if (e.keyCode == KeyEvent.KEYCODE_ESCAPE) { s.viewer = null; return true }
    return false
}

/** Shows or hides the system bars (swipe brings them back transiently); restores them on dispose. */
@Composable
internal fun ImmersiveBars(window: Window, visible: Boolean) {
    val view = LocalView.current
    DisposableEffect(visible) {
        val c = WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Screen 4: full-screen pager over [req].items. Closed with s.viewer = null. */
@Composable
fun Viewer(s: AppState, req: ViewerRequest) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Follow MediaStore: favorites refresh, trashed/deleted items drop out. Items not in s.all (e.g. opened from the
    // trash) stay as they were.
    val known = remember(req) { s.all.mapTo(HashSet()) { it.id } }
    val items = remember(req, s.all) {
        val byId = s.all.associateBy { it.id }
        req.items.mapNotNull { if (it.id in known) byId[it.id] else it }
    }
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { s.viewer = null }
        return
    }
    val pager = rememberPagerState(req.index.coerceIn(0, req.items.lastIndex)) { items.size }
    val current = items[pager.currentPage.coerceIn(0, items.lastIndex)]
    var chrome by remember { mutableStateOf(true) }
    var detail by remember { mutableStateOf<MediaItem?>(null) }
    var shareItem by remember { mutableStateOf<MediaItem?>(null) }
    var playing by remember { mutableStateOf<MediaItem?>(null) }
    var motion by remember { mutableStateOf<Pair<MediaItem, LongRange>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val hdr = remember { mutableStateMapOf<Long, Boolean>() }
    val zooms = remember { HashMap<Long, ZoomState>() }

    fun close() { s.viewer = null }
    BackHandler { if (playing != null) playing = null else close() }

    ImmersiveBars(s.activity.window, chrome && playing == null)
    // Ultra HDR: the panel's HDR headroom only while an image with a gainmap is the current page.
    val currentHdr = hdr[current.id] == true && playing == null
    DisposableEffect(currentHdr) {
        if (Build.VERSION.SDK_INT >= 34) s.activity.window.colorMode = if (currentHdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        onDispose { if (Build.VERSION.SDK_INT >= 34) s.activity.window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT }
    }

    val keys by rememberUpdatedState { e: KeyEvent ->
        val ctrlAlt = e.isAltPressed
        when (e.keyCode) {
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DEL -> { if (playing != null) playing = null else if (detail != null) detail = null else close(); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { scope.launch { pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0)) }; true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { scope.launch { pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(items.lastIndex)) }; true }
            KeyEvent.KEYCODE_SPACE -> { if (playing != null) false else { if (current.video) playing = current else chrome = !chrome; true } }
            KeyEvent.KEYCODE_F -> { toggleFavorite(s, listOf(current)); true }
            KeyEvent.KEYCODE_FORWARD_DEL -> { trashItems(s, listOf(current)); true }
            KeyEvent.KEYCODE_I -> { detail = current; true }
            KeyEvent.KEYCODE_ENTER -> if (ctrlAlt) { detail = current; true } else false
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> { zooms[current.id]?.keyboardZoom(1.5f); true }
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> { zooms[current.id]?.keyboardZoom(1 / 1.5f); true }
            else -> false
        }
    }
    DisposableEffect(Unit) {
        ViewerController.handler = { keys(it) }
        onDispose { ViewerController.handler = null }
    }

    playing?.let { v ->
        VideoPlayer(s, v.uri, v.name, listOf(Fmt.dateTime(v.taken), v.bucket).filter { it.isNotEmpty() }.joinToString(" · "), onBack = { playing = null })
        return
    }

    val fade = (1f - kotlin.math.abs(dragY) / 1200f).coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = fade))
            // Swipe down to close. ZoomImage consumes drags while zoomed, so this only sees them at fit.
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { if (dragY > 250f) close() else dragY = 0f },
                    onDragCancel = { dragY = 0f },
                ) { c, dy -> if (dragY + dy > 0f || dragY > 0f) { dragY = (dragY + dy).coerceAtLeast(0f); c.consume() } }
            },
    ) {
        HorizontalPager(
            pager,
            Modifier.fillMaxSize().graphicsLayer { translationY = dragY; val k = 1f - dragY / 4000f; scaleX = k; scaleY = k },
            beyondViewportPageCount = 1,
            key = { items.getOrNull(it)?.id ?: it },
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            if (item.video) {
                VideoPage(item, onTap = { chrome = !chrome }, onPlay = { playing = item })
            } else {
                val zs = rememberZoomState(item)
                DisposableEffect(item.id) { zooms[item.id] = zs; onDispose { zooms.remove(item.id) } }
                ZoomImage(
                    item, Modifier.fillMaxSize(), zs,
                    onTap = { chrome = !chrome },
                    onMotionHold = { down ->
                        if (!down) motion = null
                        else scope.launch { MotionPhoto.locate(ctx.contentResolver, item)?.let { motion = item to it } }
                    },
                    onDecoded = { b: Bitmap -> if (Build.VERSION.SDK_INT >= 34 && b.hasGainmap()) hdr[item.id] = true },
                )
            }
        }

        motion?.let { (item, range) -> MotionClip(item, range, Modifier.fillMaxSize()) }

        if (chrome && dragY == 0f) {
            // Top bar
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent)))
                    .statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Color.White) }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(Fmt.dayFull(current.taken), color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(Fmt.time(current.taken), current.bucket).filter { it.isNotEmpty() }.joinToString(" · "),
                        color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (hdr[current.id] == true) {
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .18f)).padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.HdrOn, null, Modifier.size(18.dp), tint = Color.White)
                        Text("Ultra HDR", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Lainnya", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Buka dengan…") }, {
                            menu = false
                            val i = Intent(Intent.ACTION_VIEW).setDataAndType(current.uri, current.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { ctx.startActivity(Intent.createChooser(i, null)) }
                        })
                        if (!current.video) DropdownMenuItem({ Text("Jadikan wallpaper") }, {
                            menu = false
                            val i = Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(current.uri, current.mime)
                                .putExtra("mimeType", current.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { ctx.startActivity(Intent.createChooser(i, "Jadikan sebagai")) }
                        })
                        DropdownMenuItem({ Text("Pindah ke folder terkunci") }, { menu = false; lockItems(s, listOf(current)) })
                    }
                }
            }
            // Filmstrip + actions
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Filmstrip(items, pager.currentPage) { scope.launch { pager.animateScrollToPage(it) } }
                Row(
                    Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .55f)).navigationBarsPadding().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                ) {
                    BarAction(Icons.Filled.Share, "Bagikan") {
                        if (canPrivateShare(listOf(current))) shareItem = current else shareItems(ctx, listOf(current))
                    }
                    BarAction(if (current.favorite) Icons.Filled.Star else Icons.Filled.StarBorder, "Favorit") { toggleFavorite(s, listOf(current)) }
                    BarAction(Icons.Filled.Edit, "Edit") {
                        val i = Intent(Intent.ACTION_EDIT).setDataAndType(current.uri, current.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        runCatching { ctx.startActivity(Intent.createChooser(i, "Edit dengan")) }.onFailure { s.snack("Tidak ada aplikasi editor") }
                    }
                    BarAction(Icons.Filled.Info, "Detail") { detail = current }
                    BarAction(Icons.Filled.Delete, "Sampah") { trashItems(s, listOf(current)) }
                }
            }
        }
    }
    detail?.let { DetailSheet(s, it) { detail = null } }
    shareItem?.let { ShareOptions(s, listOf(it)) { shareItem = null } }
}

@Composable
private fun VideoPage(item: MediaItem, onTap: () -> Unit, onPlay: () -> Unit) {
    val cr = LocalContext.current.contentResolver
    Box(Modifier.fillMaxSize().clickable(onClick = onTap), contentAlignment = Alignment.Center) {
        val poster by produceState(Thumbs.cached(item, Thumbs.LARGE), item.id) { if (value == null) value = Thumbs.load(cr, item, Thumbs.LARGE) }
        poster?.let {
            androidx.compose.foundation.Image(
                it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconButton(onPlay, Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = .45f))) {
                Icon(Icons.Filled.PlayArrow, "Putar", Modifier.size(44.dp), tint = Color.White)
            }
            Text(
                Fmt.duration(item.durationMs),
                Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .45f)).padding(horizontal = 10.dp, vertical = 4.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Plays the MP4 embedded in a motion photo while the finger is held. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun MotionClip(item: MediaItem, range: LongRange, modifier: Modifier) {
    val ctx = LocalContext.current
    val player = remember(item.id, range) {
        val upstream = DefaultDataSource.Factory(ctx)
        val source = ProgressiveMediaSource.Factory { ByteRangeDataSource(upstream.createDataSource(), range.first, range.last - range.first + 1) }
            .createMediaSource(ExoMediaItem.fromUri(item.uri))
        ExoPlayer.Builder(ctx).build().apply {
            setMediaSource(source)
            repeatMode = ExoPlayer.REPEAT_MODE_ONE
            prepare()
            play()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    ContentFrame(player = player, modifier = modifier)
}

@Composable
private fun Filmstrip(items: List<MediaItem>, current: Int, onPick: (Int) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(current) { list.animateScrollToItem((current - 3).coerceAtLeast(0)) }
    LazyRow(
        Modifier.fillMaxWidth().height(56.dp).padding(bottom = 8.dp),
        state = list,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
            val on = i == current
            Thumb(
                item, 256,
                Modifier.width(if (on) 44.dp else 30.dp).height(40.dp).clip(RoundedCornerShape(4.dp))
                    .then(if (on) Modifier.border(2.dp, Color.White, RoundedCornerShape(4.dp)) else Modifier.graphicsLayer { alpha = .6f })
                    .clickable { onPick(i) },
            )
        }
    }
}

@Composable
private fun BarAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = Color.White)
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
