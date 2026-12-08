package dev.raka.ngallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.Screen
import dev.raka.ngallery.media.Album
import dev.raka.ngallery.media.Filter
import dev.raka.ngallery.media.Thumb
import dev.raka.ngallery.media.Thumbs

/** Album names created via '+'; offered in the move picker before they exist in MediaStore. */
internal val pendingAlbums = mutableStateListOf<String>()

/** Albums biggest-first, pinned ones (s.prefs.pinned) first in pin order. */
internal fun sortedAlbums(s: AppState): List<Album> {
    val pinned = s.prefs.pinned
    return s.repo.albums(s.all).sortedBy { val i = pinned.indexOf(it.bucketId); if (i < 0) Int.MAX_VALUE else i }
}

/** One UI shows DCIM/Camera as "Kamera". */
internal fun albumLabel(album: Album): String = if (album.path.equals("DCIM/Camera/", ignoreCase = true)) "Kamera" else album.name

internal fun albumIcon(name: String): ImageVector = when {
    name.equals("Camera", true) || name.equals("Kamera", true) -> Icons.Filled.PhotoCamera
    name.equals("Screenshots", true) || name.contains("screenshot", true) -> Icons.Filled.Screenshot
    else -> Icons.Filled.Folder
}

/** Simple top bar used by stack screens (back + title + count). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseTopBar(s: AppState, title: String, subtitle: String? = null, back: Boolean = true) {
    TopAppBar(
        windowInsets = WindowInsets(0),
        navigationIcon = {
            if (back) {
                IconButton(onClick = { s.onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
            }
        },
        title = {
            Column {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

/** Screen 3: albums tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumsTab(s: AppState, modifier: Modifier = Modifier) {
    var pinVersion by remember { mutableIntStateOf(0) }
    val albums = remember(s.all, pinVersion) { sortedAlbums(s) }
    val favCount = remember(s.all) { s.all.count { it.favorite } }
    val videos = remember(s.all) { s.all.filter { it.video } }
    val trashCount = rememberTrashCount(s)
    var newAlbum by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    Column(modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Album") },
            actions = { IconButton(onClick = { newAlbum = true }) { Icon(Icons.Filled.Add, "Album baru") } },
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(160.dp), // 2 columns on a phone, more on wide screens
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        ) {
            items(albums.size, key = { albums[it].bucketId }) { i ->
                AlbumCard(s, albums[i], onPinChanged = { pinVersion++ })
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Utilitas",
                    Modifier.padding(start = 10.dp, top = 16.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant,
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                UtilRow(Icons.Filled.Star, "Favorit", "${Fmt.count(favCount)} item", cs.onSurfaceVariant) {
                    s.push(Screen.Filtered(Filter.Favorites))
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                UtilRow(Icons.Filled.Movie, "Video", "${Fmt.count(videos.size)} item · ${Fmt.size(videos.sumOf { it.size })}", cs.onSurfaceVariant) {
                    s.push(Screen.Filtered(Filter.Videos))
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                UtilRow(Icons.Filled.Lock, "Folder terkunci", "Terkunci", cs.onSurfaceVariant) { s.push(Screen.Vault) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                UtilRow(Icons.Filled.Delete, "Sampah", "${Fmt.count(trashCount)} item · dihapus permanen setelah 30 hari", cs.error) {
                    s.push(Screen.Filtered(Filter.Trash))
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                val rel = s.availableUpdate
                val sub = when {
                    s.checkingUpdate -> "Memeriksa pembaruan…"
                    rel != null -> "Versi ${rel.version} tersedia"
                    s.appVersion.isNotEmpty() -> "Versi ${s.appVersion}"
                    else -> "Periksa rilis terbaru"
                }
                UtilRow(
                    Icons.Filled.SystemUpdate,
                    "Pembaruan aplikasi",
                    sub,
                    if (rel != null) cs.primary else cs.onSurfaceVariant,
                ) { s.checkForUpdates(manual = true) }
            }
        }
    }

    if (newAlbum) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newAlbum = false },
            title = { Text("Album baru") },
            text = {
                Column {
                    Text(
                        "Album baru muncul di sini setelah kamu memindahkan foto atau video ke dalamnya.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Nama album") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        pendingAlbums += name.trim()
                        newAlbum = false
                        s.snack("Pilih item, lalu Pindah ke \"${name.trim()}\"")
                    },
                ) { Text("Buat") }
            },
            dismissButton = { TextButton(onClick = { newAlbum = false }) { Text("Batal") } },
        )
    }
}

@Composable
private fun AlbumCard(s: AppState, album: Album, onPinChanged: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val pinned = album.bucketId in s.prefs.pinned
    Column(
        Modifier
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .combinedClickable(
                onClick = { s.push(Screen.AlbumView(album)) },
                onLongClick = { menu = true },
            ),
    ) {
        Box {
            Thumb(album.cover, Thumbs.LARGE, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(if (pinned) "Lepas sematan" else "Sematkan") },
                    onClick = {
                        menu = false
                        s.prefs.pinned = if (pinned) s.prefs.pinned - album.bucketId else s.prefs.pinned + album.bucketId
                        onPinChanged()
                    },
                )
            }
        }
        Text(albumLabel(album), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Fmt.count(album.count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UtilRow(icon: ImageVector, title: String, subtitle: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = color)
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Album contents (stack screen). */
@Composable
fun AlbumScreen(s: AppState, album: Album, modifier: Modifier = Modifier) {
    val items = remember(s.all) { s.all.filter { it.bucketId == album.bucketId } }
    Column(modifier.fillMaxSize()) {
        if (s.selection.isNotEmpty()) SelectionTopBar(s, items)
        else BrowseTopBar(s, albumLabel(album), "${Fmt.count(items.size)} item")
        Box(Modifier.weight(1f)) {
            if (items.isEmpty()) {
                Text("Album kosong", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                MediaGrid(s, items)
            }
        }
    }
}

/** Favorites / Videos (stack screen). */
@Composable
fun FilteredScreen(s: AppState, filter: Filter, modifier: Modifier = Modifier) {
    val items = remember(s.all, filter) {
        when (filter) {
            Filter.Videos -> s.all.filter { it.video }
            Filter.Favorites -> s.all.filter { it.favorite }
            else -> emptyList()
        }
    }
    val title = if (filter == Filter.Videos) "Video" else "Favorit"
    Column(modifier.fillMaxSize()) {
        if (s.selection.isNotEmpty()) SelectionTopBar(s, items)
        else BrowseTopBar(s, title, "${Fmt.count(items.size)} item")
        Box(Modifier.weight(1f)) {
            if (items.isEmpty()) {
                Text("Tidak ada item", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                MediaGrid(s, items)
            }
        }
    }
}
