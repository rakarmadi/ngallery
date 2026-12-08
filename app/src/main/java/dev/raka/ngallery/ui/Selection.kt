package dev.raka.ngallery.ui

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.media.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Share via ACTION_SEND / ACTION_SEND_MULTIPLE with read grants. */
internal fun shareItems(ctx: Context, items: List<MediaItem>) {
    if (items.isEmpty()) return
    val uris = items.map { it.uri }
    val kinds = items.mapTo(LinkedHashSet()) { it.mime.substringBefore('/') }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intent.type = if (kinds.size == 1) "${kinds.first()}/*" else "*/*"
    val clip = ClipData("media", arrayOf(items.first().mime), ClipData.Item(uris[0]))
    uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
    intent.clipData = clip
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(Intent.createChooser(intent, "Bagikan")) }
}

/** Runs a MediaStore create*Request. False if declined; a failure (e.g. too many items for one request) is reported. */
internal suspend fun approve(s: AppState, request: () -> PendingIntent): Boolean = try {
    s.request(request())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    s.snack("Sistem menolak permintaan ini")
    false
}

// Bulk actions run in the app scope: the bar or menu that started them leaves composition when the selection clears.

internal fun trashItems(s: AppState, items: List<MediaItem>) {
    if (items.isEmpty()) return
    val uris = items.map { it.uri }
    s.scope.launch {
        if (!approve(s) { s.repo.trashRequest(uris) }) return@launch
        s.selection.clear()
        val r = s.snackbar.showSnackbar("${Fmt.count(items.size)} item dipindah ke sampah", "Urungkan", duration = SnackbarDuration.Short)
        if (r == SnackbarResult.ActionPerformed) approve(s) { s.repo.trashRequest(uris, false) }
    }
}

internal fun restoreItems(s: AppState, items: List<MediaItem>) {
    if (items.isEmpty()) return
    s.scope.launch {
        if (approve(s) { s.repo.trashRequest(items.map { it.uri }, false) }) {
            s.selection.clear()
            s.snack("${Fmt.count(items.size)} item dipulihkan")
        }
    }
}

internal fun deleteItems(s: AppState, items: List<MediaItem>) {
    if (items.isEmpty()) return
    s.scope.launch {
        if (approve(s) { s.repo.deleteRequest(items.map { it.uri }) }) {
            s.selection.clear()
            s.snack("${Fmt.count(items.size)} item dihapus permanen")
        }
    }
}

/** Favorite all, or unfavorite when all are favorites already. */
internal fun toggleFavorite(s: AppState, items: List<MediaItem>) {
    if (items.isEmpty()) return
    val on = !items.all { it.favorite }
    s.scope.launch {
        if (approve(s) { s.repo.favoriteRequest(items.map { it.uri }, on) }) {
            s.selection.clear()
            s.snack(if (on) "Ditambahkan ke favorit" else "Dihapus dari favorit")
        }
    }
}

internal fun lockItems(s: AppState, items: List<MediaItem>) {
    if (items.isEmpty()) return
    s.moveToVault = items
    s.selection.clear()
}

private fun moveItems(s: AppState, items: List<MediaItem>, path: String) {
    if (items.isEmpty()) return
    val uris = items.map { it.uri }
    s.scope.launch {
        if (!approve(s) { s.repo.writeRequest(uris) }) return@launch
        val n = s.repo.move(uris, path)
        s.selection.clear()
        if (n > 0) pendingAlbums.removeAll { path == "Pictures/$it/" } // now a real album
        s.snack(if (n == 0) "Gagal memindahkan" else "${Fmt.count(n)} item dipindahkan")
    }
}

/** Contextual top bar (screen 2): "N dipilih" + total size + select-all of the visible list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(s: AppState, items: List<MediaItem>, modifier: Modifier = Modifier) {
    TopAppBar(
        modifier = modifier,
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        navigationIcon = { IconButton(onClick = { s.selection.clear() }) { Icon(Icons.Filled.Close, "Batal") } },
        title = {
            Column {
                Text("${Fmt.count(s.selection.size)} dipilih", style = MaterialTheme.typography.titleMedium)
                Text(
                    Fmt.size(s.selection.values.sumOf { it.size }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            IconButton(onClick = { items.forEach { s.selection[it.id] = it } }) {
                Icon(Icons.Filled.SelectAll, "Pilih semua")
            }
        },
    )
}

/** Bottom action bar in selection mode. [trashMode] = inside the trash screen (Pulihkan / Hapus permanen). */
@Composable
fun SelectionActionBar(s: AppState, trashMode: Boolean, modifier: Modifier = Modifier) {
    var shareSelection by remember { mutableStateOf<List<MediaItem>?>(null) }
    var showMove by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun sel() = s.selection.values.toList()

    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (trashMode) {
                Action(Icons.Filled.RestoreFromTrash, "Pulihkan") { restoreItems(s, sel()) }
                Action(Icons.Filled.DeleteForever, "Hapus permanen", danger = true) { confirmDelete = true }
            } else {
                Action(Icons.Filled.Share, "Bagikan") {
                    val chosen = sel()
                    if (canPrivateShare(chosen)) shareSelection = chosen else shareItems(s.activity, chosen)
                }
                Action(Icons.Filled.Star, "Favorit") { toggleFavorite(s, sel()) }
                Action(Icons.Filled.Lock, "Kunci") { lockItems(s, sel()) }
                Action(Icons.AutoMirrored.Filled.DriveFileMove, "Pindah") { showMove = true }
                Action(Icons.Filled.Delete, "Sampah", danger = true) { trashItems(s, sel()) }
            }
        }
    }

    shareSelection?.let { items -> ShareOptions(s, items) { shareSelection = null } }
    if (showMove) {
        AlbumPickerDialog(s, onDismiss = { showMove = false }) { path ->
            showMove = false
            moveItems(s, sel(), path)
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Hapus permanen?") },
            text = { Text("${Fmt.count(s.selection.size)} item dihapus permanen. Ini tidak bisa diurungkan.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    deleteItems(s, sel())
                }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Batal") } },
        )
    }
}

/** Icon-over-label action button (selection bar, trash bar). */
@Composable
internal fun Action(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else LocalContentColor.current
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).widthIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = color)
        Text(label, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Move-to-album picker: existing albums, pending new albums, or "Album baru" (Pictures/<name>/). */
@Composable
private fun AlbumPickerDialog(s: AppState, onDismiss: () -> Unit, onPath: (String) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Album baru") },
            text = {
                Column {
                    Text(
                        "Album dibuat di Pictures/ dan muncul setelah item dipindahkan ke sana.",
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
                    onClick = { onPath("Pictures/${name.trim()}/") },
                ) { Text("Pindahkan") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Kembali") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pindah ke album") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                val albums = sortedAlbums(s)
                items(albums.size) { i ->
                    val album = albums[i]
                    Row(
                        Modifier.fillMaxWidth().clickable { onPath(album.path) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(albumIcon(album.name), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(albumLabel(album), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${Fmt.count(album.count)} item",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(pendingAlbums.size) { i ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPath("Pictures/${pendingAlbums[i]}/") }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(pendingAlbums[i], Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                item {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Album baru", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
