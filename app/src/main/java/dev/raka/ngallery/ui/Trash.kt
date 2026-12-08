package dev.raka.ngallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.media.Filter
import dev.raka.ngallery.media.MediaItem

/** Items in the MediaStore trash, re-counted on every MediaStore change. */
@Composable
internal fun rememberTrashCount(s: AppState): Int {
    val n by produceState(0, s) { s.repo.version.collect { value = s.repo.query(Filter.Trash).size } }
    return n
}

/** Screen 7: the MediaStore trash (shared with other apps), grouped by days until the system deletes each item. */
@Composable
fun TrashScreen(s: AppState, modifier: Modifier = Modifier) {
    // Most days left first (= trashed most recently); the days-left grouping relies on this order.
    val items by produceState<List<MediaItem>?>(null, s) {
        s.repo.version.collect { value = s.repo.query(Filter.Trash).sortedByDescending { it.expires } }
    }
    var confirmEmpty by remember { mutableStateOf(false) }
    val list = items.orEmpty()
    val cs = MaterialTheme.colorScheme

    Column(modifier.fillMaxSize()) {
        if (s.selection.isNotEmpty()) SelectionTopBar(s, list)
        else BrowseTopBar(s, "Sampah", "${Fmt.count(list.size)} item · ${Fmt.size(list.sumOf { it.size })}")
        if (list.isNotEmpty()) {
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                color = cs.surfaceContainer,
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.Info, null, tint = cs.primary)
                    Text(
                        "Item dihapus permanen oleh sistem 30 hari setelah masuk sampah. " +
                            "Sampah ini juga dipakai bersama aplikasi galeri lain.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
        Box(Modifier.weight(1f)) {
            when {
                items == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> Text("Sampah kosong", Modifier.align(Alignment.Center), color = cs.onSurfaceVariant)
                else -> MediaGrid(
                    s, list,
                    columns = if (s.wide) columnsOf(s) else 3,
                    zoomable = s.wide,
                    fastScroll = false,
                    grouping = Grouping.DaysLeft,
                    trash = true,
                )
            }
        }
        if (s.selection.isEmpty() && list.isNotEmpty()) {
            Surface(Modifier.fillMaxWidth(), color = cs.surfaceContainer) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Action(Icons.Filled.RestoreFromTrash, "Pulihkan semua") { restoreItems(s, list) }
                    Action(Icons.Filled.Delete, "Kosongkan", danger = true) { confirmEmpty = true }
                }
            }
        }
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Kosongkan sampah?") },
            text = { Text("${Fmt.count(list.size)} item dihapus permanen. Ini tidak bisa diurungkan.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    deleteItems(s, list)
                }) { Text("Kosongkan", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Batal") } },
        )
    }
}
