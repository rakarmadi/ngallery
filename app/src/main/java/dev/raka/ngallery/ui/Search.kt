package dev.raka.ngallery.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.Places
import dev.raka.ngallery.media.findDuplicates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** True while the search field has focus: browseKey then leaves Space, arrows, Ctrl+A… to the text field. */
internal var searchFocused = false

private enum class Range { Any, Month, Year, Custom }

private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Fmt.ID)

private fun startOf(d: LocalDate): Long = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** DateRangePicker selections are UTC midnights. */
private fun utcDay(ms: Long): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(ms, 86_400_000L))

private fun rangeLabel(range: Range, from: Long, to: Long): String = when (range) {
    Range.Any -> "Tanggal"
    Range.Month -> Fmt.monthShort(System.currentTimeMillis())
    Range.Year -> LocalDate.now().year.toString()
    Range.Custom -> "${dayMonth.format(Fmt.localDate(from))} – ${dayMonth.format(Fmt.localDate(to - 1))}"
}

/** Screen 13: file name, album and city (EXIF GPS, see Places) search with date / type / album / size filters. */
@Composable
fun SearchScreen(s: AppState, modifier: Modifier = Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    var range by rememberSaveable { mutableStateOf(Range.Any) }
    // Custom range: first local day start (inclusive) to the day after the last one (exclusive), epoch ms.
    var from by rememberSaveable { mutableStateOf(0L) }
    var to by rememberSaveable { mutableStateOf(0L) }
    var video by rememberSaveable { mutableStateOf(false) }
    var album by rememberSaveable { mutableStateOf<Long?>(null) }
    var big by rememberSaveable { mutableStateOf(false) }
    var screenshots by rememberSaveable { mutableStateOf(false) }
    var gifs by rememberSaveable { mutableStateOf(false) }
    var duplicates by rememberSaveable { mutableStateOf(false) }
    var duplicateRanks by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var duplicateProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var duplicateFailures by remember { mutableStateOf(0) }
    LaunchedEffect(duplicates, s.all) {
        duplicateRanks = emptyMap()
        duplicateFailures = 0
        if (duplicates) {
            duplicateProgress = 0 to 0
            try {
                val result = findDuplicates(s.activity.contentResolver, s.all) { done, total -> duplicateProgress = done to total }
                duplicateRanks = result.items.mapIndexed { index, item -> item.id to index }.toMap()
                duplicateFailures = result.failed
            } finally { duplicateProgress = null }
        }
    }
    var dateMenu by remember { mutableStateOf(false) }
    var albumMenu by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    val albums = remember(s.all) { sortedAlbums(s) }
    val placesTick by Places.version.collectAsStateWithLifecycle()
    val indexing by Places.progress.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme
    DisposableEffect(Unit) { onDispose { searchFocused = false } }

    val active = query.isNotBlank() || range != Range.Any || video || album != null || big || screenshots || gifs || duplicates
    val results by produceState<List<MediaItem>?>(null, s.all, query, range, from, to, video, album, big, screenshots, gifs, duplicates, duplicateRanks, placesTick) {
        if (!active) {
            value = null
            return@produceState
        }
        delay(150) // typing: filter once the user pauses
        val terms = query.lowercase(Fmt.ID).split(' ').filter { it.isNotBlank() }
        val today = LocalDate.now()
        val span = when (range) {
            Range.Any -> null
            Range.Month -> startOf(today.withDayOfMonth(1))..Long.MAX_VALUE
            Range.Year -> startOf(today.withDayOfYear(1))..Long.MAX_VALUE
            Range.Custom -> from until to
        }
        val all = s.all
        val onlyVideo = video
        val bucket = album
        val large = big
        val onlyScreenshots = screenshots
        val onlyGifs = gifs
        val onlyDuplicates = duplicates
        val ranks = duplicateRanks
        value = withContext(Dispatchers.Default) {
            val filtered = all.filter { m ->
                (!onlyVideo || m.video) && (bucket == null || m.bucketId == bucket) && (!large || m.size > 100_000_000L) &&
                    (!onlyScreenshots || m.path.contains("screenshots", ignoreCase = true) || m.name.startsWith("screenshot", ignoreCase = true)) &&
                    (!onlyGifs || m.mime.equals("image/gif", ignoreCase = true)) &&
                    (!onlyDuplicates || m.id in ranks) &&
                    (span == null || m.taken in span) &&
                    (terms.isEmpty() || "${m.name} ${m.bucket} ${Places.place(m).orEmpty()}".lowercase(Fmt.ID).let { h -> terms.all { it in h } })
            }
            if (onlyDuplicates) filtered.sortedBy { ranks[it.id] } else filtered
        }
    }

    Column(modifier.fillMaxSize()) {
        if (s.selection.isNotEmpty()) {
            SelectionTopBar(s, results.orEmpty())
        } else {
            SearchField(
                query = query,
                onQuery = { query = it },
                onDone = { focus.clearFocus() },
                onReindex = if (indexing == null) ({
                    Places.reset()
                    Places.ensureIndexing(s.activity.applicationContext, s.all)
                }) else null,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
                FilterChip(
                    selected = range != Range.Any,
                    onClick = { dateMenu = true },
                    label = { Text(rangeLabel(range, from, to)) },
                    leadingIcon = { Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp)) },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
                )
                DropdownMenu(expanded = dateMenu, onDismissRequest = { dateMenu = false }) {
                    DropdownMenuItem(text = { Text("Semua tanggal") }, onClick = { range = Range.Any; dateMenu = false })
                    DropdownMenuItem(text = { Text("Bulan ini") }, onClick = { range = Range.Month; dateMenu = false })
                    DropdownMenuItem(text = { Text("Tahun ini") }, onClick = { range = Range.Year; dateMenu = false })
                    DropdownMenuItem(text = { Text("Pilih rentang…") }, onClick = { dateMenu = false; picker = true })
                }
            }
            FilterChip(
                selected = video,
                onClick = { video = !video },
                label = { Text("Video") },
                leadingIcon = { Icon(Icons.Filled.Movie, null, Modifier.size(16.dp)) },
            )
            Box {
                val current = albums.firstOrNull { it.bucketId == album }
                FilterChip(
                    selected = current != null,
                    onClick = { albumMenu = true },
                    label = { Text(current?.let { albumLabel(it) } ?: "Album") },
                    leadingIcon = { Icon(albumIcon(current?.name.orEmpty()), null, Modifier.size(16.dp)) },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
                )
                DropdownMenu(expanded = albumMenu, onDismissRequest = { albumMenu = false }) {
                    DropdownMenuItem(text = { Text("Semua album") }, onClick = { album = null; albumMenu = false })
                    albums.forEach { a ->
                        DropdownMenuItem(
                            text = { Text("${albumLabel(a)} · ${Fmt.count(a.count)}") },
                            leadingIcon = { Icon(albumIcon(a.name), null) },
                            onClick = { album = a.bucketId; albumMenu = false },
                        )
                    }
                }
            }
            FilterChip(selected = big, onClick = { big = !big }, label = { Text("> 100 MB") })
            FilterChip(selected = screenshots, onClick = { screenshots = !screenshots }, label = { Text("Screenshot") })
            FilterChip(selected = gifs, onClick = { gifs = !gifs }, label = { Text("GIF") })
            FilterChip(selected = duplicates, onClick = { duplicates = !duplicates }, label = { Text("Duplikat persis") })
        }
        indexing?.let { (done, total) ->
            Text(
                "Mengindeks lokasi foto… ${Fmt.count(done)}/${Fmt.count(total)}",
                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        duplicateProgress?.let { (done, total) ->
            Text(
                "Memeriksa duplikat… ${Fmt.count(done)}/${Fmt.count(total)}",
                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        if (duplicates && duplicateProgress == null) {
            Text(
                "File dengan isi identik. Periksa sebelum menghapus; tidak ada yang dihapus otomatis." +
                    if (duplicateFailures > 0) " ${Fmt.count(duplicateFailures)} file gagal dibaca." else "",
                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        val r = results
        Box(Modifier.weight(1f)) {
            when {
                r == null -> Text(
                    "Cari nama file, nama album, atau kota.",
                    Modifier.align(Alignment.Center).padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = cs.onSurfaceVariant,
                )
                r.isEmpty() -> Text(if (duplicateProgress != null) "Memeriksa…" else "Tidak ada hasil", Modifier.align(Alignment.Center), color = cs.onSurfaceVariant)
                else -> Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${Fmt.count(r.size)} hasil", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    }
                    MediaGrid(
                        s, r, Modifier.weight(1f),
                        columns = if (s.wide) columnsOf(s) else 3,
                        zoomable = s.wide,
                        grouping = Grouping.None,
                    )
                }
            }
        }
    }

    if (picker) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { picker = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        state.selectedStartDateMillis?.let { a ->
                            from = startOf(utcDay(a))
                            to = startOf(utcDay(state.selectedEndDateMillis ?: a).plusDays(1))
                            range = Range.Custom
                        }
                        picker = false
                    },
                ) { Text("Terapkan") }
            },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("Batal") } },
        ) {
            DateRangePicker(state, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onDone: () -> Unit, onReindex: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(56.dp),
        shape = RoundedCornerShape(28.dp),
        color = cs.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = cs.onSurfaceVariant)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp).onFocusChanged { searchFocused = it.isFocused },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onDone() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Cari foto dan video", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Close, "Hapus teks") }
            }
            if (onReindex != null) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Lainnya") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Indeks ulang lokasi") },
                            onClick = { menu = false; onReindex() },
                        )
                    }
                }
            }
        }
    }
}
