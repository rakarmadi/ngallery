package dev.raka.ngallery.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.Screen
import dev.raka.ngallery.Tab
import dev.raka.ngallery.media.Filter
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.Places
import dev.raka.ngallery.media.Thumb
import dev.raka.ngallery.media.Thumbs

private val NAV = listOf(
    Triple(Tab.Photos, "Foto", Icons.Filled.Image),
    Triple(Tab.Albums, "Album", Icons.Filled.PhotoAlbum),
    Triple(Tab.Search, "Cari", Icons.Filled.Search),
)

/** App shell: phone layout (bottom nav) or wide layout (≥ 840dp: DeX, Fold, tablet), plus the overlays. */
@Composable
fun App(s: AppState) {
    BackHandler(enabled = s.canGoBack) { s.onBack() }
    LaunchedEffect(s.all) { if (s.loaded) Places.ensureIndexing(s.activity.applicationContext, s.all) }
    val holder = rememberSaveableStateHolder()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        // Written during composition (not in a SideEffect) so the grids below use the right column count in this pass.
        s.wide = wide
        when {
            s.top == Screen.Vault -> Surface(Modifier.fillMaxSize()) { VaultScreen(s) }
            wide -> WideLayout(s, holder)
            else -> PhoneLayout(s, holder)
        }
        s.viewer?.let {
            Viewer(s, it)
            // The layout's snackbar is under the viewer; viewer actions (trash + Urungkan) need one on top.
            SnackbarHost(s.snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
        }
        s.moveToVault?.let { MoveToVaultDialog(s, it) }
        s.updateDialog?.let { UpdateDialog(s, it) { s.updateDialog = null } }
    }
}

/** Current tab or pushed screen. Each keeps its saveable state (scroll position, filters) while away. */
@Composable
private fun Content(s: AppState, holder: SaveableStateHolder) {
    val top = s.top
    val key = when (top) {
        is Screen.AlbumView -> "album:${top.album.bucketId}"
        is Screen.Filtered -> "filter:${top.filter}"
        else -> "tab:${s.tab}"
    }
    holder.SaveableStateProvider(key) {
        when {
            top is Screen.AlbumView -> AlbumScreen(s, top.album)
            top is Screen.Filtered && top.filter == Filter.Trash -> TrashScreen(s)
            top is Screen.Filtered -> FilteredScreen(s, top.filter)
            s.tab == Tab.Photos -> TimelineScreen(s)
            s.tab == Tab.Albums -> AlbumsTab(s)
            else -> SearchScreen(s)
        }
    }
}

private fun inTrash(s: AppState) = s.top == Screen.Filtered(Filter.Trash)

@Composable
private fun PhoneLayout(s: AppState, holder: SaveableStateHolder) {
    Scaffold(
        snackbarHost = { SnackbarHost(s.snackbar) },
        bottomBar = {
            if (s.selection.isNotEmpty()) {
                SelectionActionBar(s, trashMode = inTrash(s))
            } else if (s.stack.isEmpty()) {
                NavigationBar {
                    NAV.forEach { (tab, label, icon) ->
                        NavigationBarItem(
                            selected = s.tab == tab,
                            onClick = { s.tab = tab },
                            icon = { Icon(icon, null) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) { Content(s, holder) }
    }
}

/** Screen 14: sidebar + grid + detail panel + shortcut bar; mouse and keyboard first. */
@Composable
private fun WideLayout(s: AppState, holder: SaveableStateHolder) {
    Scaffold(contentWindowInsets = WindowInsets(0), snackbarHost = { SnackbarHost(s.snackbar) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.weight(1f)) {
                Sidebar(s, Modifier.width(220.dp).fillMaxHeight())
                VerticalDivider()
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) { Content(s, holder) }
                    if (s.selection.isNotEmpty()) SelectionActionBar(s, trashMode = inTrash(s))
                }
                if (FocusState.detail) {
                    VerticalDivider()
                    DetailPanel(Modifier.width(300.dp).fillMaxHeight())
                }
            }
            HorizontalDivider()
            StatusBar()
        }
    }
}

@Composable
private fun Sidebar(s: AppState, modifier: Modifier) {
    val albums = remember(s.all) { sortedAlbums(s) }
    val videos = remember(s.all) { s.all.count { it.video } }
    val favorites = remember(s.all) { s.all.count { it.favorite } }
    val trash = rememberTrashCount(s)
    val top = s.top

    fun show(screen: Screen?, tab: Tab = Tab.Photos) {
        s.selection.clear()
        s.stack.clear()
        s.tab = tab
        if (screen != null) s.stack += screen
    }

    LazyColumn(modifier.padding(8.dp)) {
        item { SideHeader("Pustaka") }
        item { SideItem(Icons.Filled.Image, "Foto", s.all.size, top == null && s.tab == Tab.Photos) { show(null) } }
        item { SideItem(Icons.Filled.Movie, "Video", videos, top == Screen.Filtered(Filter.Videos)) { show(Screen.Filtered(Filter.Videos)) } }
        item { SideItem(Icons.Filled.Star, "Favorit", favorites, top == Screen.Filtered(Filter.Favorites)) { show(Screen.Filtered(Filter.Favorites)) } }
        item { SideItem(Icons.Filled.Search, "Cari", null, top == null && s.tab == Tab.Search) { show(null, Tab.Search) } }
        item { SideHeader("Album") }
        items(albums, key = { it.bucketId }) { a ->
            SideItem(albumIcon(a.name), albumLabel(a), a.count, (top as? Screen.AlbumView)?.album?.bucketId == a.bucketId) {
                show(Screen.AlbumView(a))
            }
        }
        item { SideHeader("Utilitas") }
        item { SideItem(Icons.Filled.Lock, "Folder terkunci", null, false) { s.push(Screen.Vault) } }
        item { SideItem(Icons.Filled.Delete, "Sampah", trash, inTrash(s)) { show(Screen.Filtered(Filter.Trash)) } }
        item {
            val label = s.availableUpdate?.let { "Pembaruan (${it.version})" }
                ?: if (s.checkingUpdate) "Memeriksa…" else "Pembaruan"
            SideItem(Icons.Filled.SystemUpdate, label, null, false) { s.checkForUpdates(manual = true) }
        }
    }
}

@Composable
private fun SideHeader(text: String) {
    Text(
        text,
        Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SideItem(icon: ImageVector, label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val fg = if (selected) cs.onPrimaryContainer else cs.onSurface
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (selected) cs.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (selected) fg else cs.onSurfaceVariant)
        Text(
            label,
            Modifier.weight(1f),
            color = fg,
            fontWeight = if (selected) FontWeight.SemiBold else null,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) Text(Fmt.count(count), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

/** Right panel: the focused (last clicked / keyboard) item. */
@Composable
private fun DetailPanel(modifier: Modifier) {
    val item = FocusState.items.getOrNull(FocusState.index)
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (item == null) {
            Text(
                "Pilih foto untuk melihat detail",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Thumb(item, Thumbs.LARGE, Modifier.fillMaxWidth().aspectRatio(4f / 3f))
            key(item.id) { Details(item) }
        }
    }
}

@Composable
private fun Details(item: MediaItem) {
    val cr = LocalContext.current.contentResolver
    // Shown at once; replaced by the EXIF/metadata rows (Detail.kt) when they are read.
    val quick = listOf(
        "Tanggal" to Fmt.dateTime(item.taken),
        "Ukuran" to "${Fmt.count(item.width)} × ${Fmt.count(item.height)} · ${Fmt.size(item.size)}",
    )
    val rows by produceState(quick, item.id, item.size) {
        runCatching { detailRows(cr, item) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { value = it }
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf("Nama" to item.name) + rows + ("Album" to item.bucket)).forEach { (k, v) ->
            Row {
                Text(k, Modifier.width(90.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(v, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun StatusBar() {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.heightIn(min = 30.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Shortcut("←→", "pindah item")
            Shortcut("Space", "pratinjau")
            Shortcut("Ctrl+scroll", "ukuran grid")
            Shortcut("Shift+klik", "pilih rentang")
            Shortcut("Del", "sampah")
            Shortcut("Ctrl+A", "pilih semua")
        }
    }
}

@Composable
private fun Shortcut(keys: String, label: String) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            keys,
            Modifier.border(1.dp, cs.outlineVariant, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        )
        Text(label, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

/** Hardware keyboard on the browse screens (DeX). ACTION_DOWN only; false = not consumed. */
fun browseKey(s: AppState, e: KeyEvent): Boolean {
    if (e.action != KeyEvent.ACTION_DOWN || searchFocused) return false
    val items = FocusState.items
    val i = FocusState.index
    val focused = items.getOrNull(i)
    val trash = inTrash(s)
    val targets = s.selection.values.toList().ifEmpty { listOfNotNull(focused) }

    fun focus(n: Int): Boolean {
        if (items.isEmpty()) return false
        val to = n.coerceIn(0, items.lastIndex)
        FocusState.index = to
        val a = FocusState.anchor
        if (e.isShiftPressed && a in items.indices) {
            for (j in minOf(a, to)..maxOf(a, to)) s.selection[items[j].id] = items[j]
        } else {
            FocusState.anchor = to
        }
        return true
    }

    // Trash items are selected rather than opened (same as a tap there).
    fun open(): Boolean {
        if (focused == null) return false
        if (!trash) s.open(items, i)
        else if (s.selection.remove(focused.id) == null) s.selection[focused.id] = focused
        return true
    }

    fun act(f: () -> Unit): Boolean {
        if (trash || targets.isEmpty()) return false
        f()
        return true
    }

    return when (e.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> focus(if (i < 0) 0 else i - 1)
        KeyEvent.KEYCODE_DPAD_RIGHT -> focus(if (i < 0) 0 else i + 1)
        KeyEvent.KEYCODE_DPAD_UP -> focus(if (i < 0) 0 else rowStep(i, down = false, cols = columnsOf(s)))
        KeyEvent.KEYCODE_DPAD_DOWN -> focus(if (i < 0) 0 else rowStep(i, down = true, cols = columnsOf(s)))
        KeyEvent.KEYCODE_MOVE_HOME -> focus(0)
        KeyEvent.KEYCODE_MOVE_END -> focus(items.lastIndex)
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
            if (!e.isAltPressed) open()
            else if (s.wide) { FocusState.detail = !FocusState.detail; true }
            else false
        KeyEvent.KEYCODE_SPACE -> open()
        KeyEvent.KEYCODE_FORWARD_DEL -> act { trashItems(s, targets) }
        KeyEvent.KEYCODE_F -> !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed && act { toggleFavorite(s, targets) }
        KeyEvent.KEYCODE_S -> e.isCtrlPressed && act { shareItems(s.activity, targets) }
        KeyEvent.KEYCODE_L -> e.isCtrlPressed && act { lockItems(s, targets) }
        KeyEvent.KEYCODE_A -> e.isCtrlPressed && items.isNotEmpty() && run {
            items.forEach { s.selection[it.id] = it }
            true
        }
        KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> e.isCtrlPressed && run {
            stepColumns(s, -1)
            true
        }
        KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> e.isCtrlPressed && run {
            stepColumns(s, 1)
            true
        }
        KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DEL -> s.onBack()
        else -> false
    }
}
