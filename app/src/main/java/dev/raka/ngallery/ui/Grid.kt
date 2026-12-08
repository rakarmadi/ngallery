package dev.raka.ngallery.ui

import android.content.ClipData
import android.os.Build
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MotionPhotosOn
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.raka.ngallery.Access
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.MotionPhoto
import dev.raka.ngallery.media.Places
import dev.raka.ngallery.media.Thumb
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pinch steps; the last one is month mode ("mode bulan"). */
internal val PHONE_STEPS = listOf(3, 4, 6, 10)
internal val WIDE_STEPS = listOf(6, 8, 10, 12)

private const val DAY_MS = 86_400_000L
private val shortDay = DateTimeFormatter.ofPattern("EEEE, d MMM", Fmt.ID)

/** Per item: position inside its header group and that group's size. Keyboard up/down follows the visual rows. */
internal class Groups(val pos: IntArray, val size: IntArray)

/** Focus, range anchor and grid size shared by the visible grid, the keyboard (browseKey) and the wide detail panel. */
internal object FocusState {
    /** Items of the grid on screen; empty when no grid is composed. */
    var items by mutableStateOf<List<MediaItem>>(emptyList())
    var groups: Groups? = null
    var index by mutableIntStateOf(-1)
    /** Shift+click / Shift+arrow range anchor. */
    var anchor by mutableIntStateOf(-1)
    /** Wide layout: detail panel shown (Alt+Enter toggles). */
    var detail by mutableStateOf(true)
    // Observable copies of Prefs.columns / columnsWide (SharedPreferences is not observable).
    var phoneColumns by mutableIntStateOf(4)
    var wideColumns by mutableIntStateOf(8)
}

private var columnsLoaded = false

internal fun stepsOf(s: AppState) = if (s.wide) WIDE_STEPS else PHONE_STEPS

/** Columns of the shared grids for the current layout (phone or wide). */
internal fun columnsOf(s: AppState): Int {
    if (!columnsLoaded) {
        columnsLoaded = true
        FocusState.phoneColumns = s.prefs.columns
        FocusState.wideColumns = s.prefs.columnsWide
    }
    return if (s.wide) FocusState.wideColumns else FocusState.phoneColumns
}

internal fun setColumns(s: AppState, n: Int) {
    if (s.wide) {
        FocusState.wideColumns = n
        s.prefs.columnsWide = n
    } else {
        FocusState.phoneColumns = n
        s.prefs.columns = n
    }
}

/** +1 = more (smaller) columns, -1 = fewer. */
internal fun stepColumns(s: AppState, delta: Int) {
    val steps = stepsOf(s)
    val i = steps.indexOf(columnsOf(s)).takeIf { it >= 0 } ?: 1
    setColumns(s, steps[(i + delta).coerceIn(0, steps.lastIndex)])
}

/** Item index one visual row up/down from [i]; every header group starts on a new row. */
internal fun rowStep(i: Int, down: Boolean, cols: Int): Int {
    val g = FocusState.groups ?: return i
    if (i !in g.pos.indices) return i
    val p = g.pos[i]
    val n = g.size[i]
    val start = i - p
    val col = p % cols
    return if (down) {
        when {
            p + cols < n -> i + cols
            p / cols < (n - 1) / cols -> start + n - 1 // shorter last row: its last item
            start + n <= g.pos.lastIndex -> (start + n).let { next -> next + minOf(col, g.size[next] - 1) }
            else -> i
        }
    } else {
        when {
            p >= cols -> i - cols
            start > 0 -> {
                val end = start - 1
                val pn = g.size[end]
                end - g.pos[end] + minOf((pn - 1) / cols * cols + col, pn - 1)
            }
            else -> i
        }
    }
}

internal enum class Grouping { None, Date, DaysLeft }

internal sealed interface GridRow {
    val key: Any

    class Header(val group: Any, val title: String, val items: MutableList<MediaItem>) : GridRow {
        override val key: Any get() = "h:$group"
    }

    class Cell(val item: MediaItem, val index: Int) : GridRow {
        override val key: Any get() = item.id
    }
}

/** Grid rows, each item's row index (keyboard scrolling) and its group geometry (keyboard up/down). */
private class Rows(val list: List<GridRow>, val rowOf: IntArray, val groups: Groups)

private fun buildRows(items: List<MediaItem>, grouping: Grouping, months: Boolean): Rows {
    val list = ArrayList<GridRow>(items.size + 64)
    val rowOf = IntArray(items.size)
    val pos = IntArray(items.size)
    val size = IntArray(items.size)
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    var header: GridRow.Header? = null
    var start = 0
    for ((i, item) in items.withIndex()) {
        val group: Any? = when (grouping) {
            Grouping.None -> null
            Grouping.Date -> Instant.ofEpochMilli(item.taken).atZone(zone).toLocalDate().let { if (months) YearMonth.from(it) else it }
            Grouping.DaysLeft -> ((item.expires - now + DAY_MS - 1) / DAY_MS).toInt().coerceAtLeast(0)
        }
        if (group != null && group != header?.group) {
            size.fill(i - start, start, i)
            start = i
            header = GridRow.Header(group, groupTitle(group, item), ArrayList()).also { list += it }
        }
        header?.items?.add(item)
        pos[i] = i - start
        rowOf[i] = list.size
        list += GridRow.Cell(item, i)
    }
    size.fill(items.size - start, start, items.size)
    return Rows(list, rowOf, Groups(pos, size))
}

private fun groupTitle(group: Any, first: MediaItem): String = when (group) {
    is LocalDate -> Fmt.day(group)
    is YearMonth -> Fmt.month(first.taken)
    is Int -> if (group == 0) "Segera dihapus" else "Sisa $group hari"
    else -> group.toString()
}

/**
 * Shared media grid: day/month (or days-left) headers, badges, pinch / Ctrl+scroll zoom, long-press drag-select with
 * edge auto-scroll, right-edge fast scroll. Wide layout adds the focus ring, mouse clicks, context menu and drag-out.
 * [trash]: tap selects; no context menu, drag-out or double-click open.
 */
@Composable
internal fun MediaGrid(
    s: AppState,
    items: List<MediaItem>,
    modifier: Modifier = Modifier,
    columns: Int = columnsOf(s),
    zoomable: Boolean = true,
    fastScroll: Boolean = true,
    grouping: Grouping = Grouping.Date,
    trash: Boolean = false,
) {
    val gridState = rememberLazyGridState()
    val wide = s.wide
    val selecting = s.selection.isNotEmpty()
    val months = grouping == Grouping.Date && columns == stepsOf(s).last()
    val rows = remember(items, grouping, months) { buildRows(items, grouping, months) }
    val placesTick by Places.version.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    DisposableEffect(rows) {
        val focused = FocusState.items.getOrNull(FocusState.index)?.id
        FocusState.items = items
        FocusState.groups = rows.groups
        FocusState.index = if (focused == null) -1 else items.indexOfFirst { it.id == focused }
        FocusState.anchor = FocusState.index
        onDispose {
            if (FocusState.items === items) {
                FocusState.items = emptyList()
                FocusState.groups = null
                FocusState.index = -1
            }
        }
    }

    // Focus moves (keyboard, clicks on partly visible cells) bring the cell fully into view.
    LaunchedEffect(gridState, rows) {
        snapshotFlow { FocusState.index }.drop(1).collect { i ->
            val r = rows.rowOf.getOrNull(i) ?: return@collect
            val info = gridState.layoutInfo
            val v = info.visibleItemsInfo.firstOrNull { it.index == r }
            when {
                v == null -> gridState.scrollToItem(r)
                v.offset.y < info.viewportStartOffset -> gridState.scrollBy((v.offset.y - info.viewportStartOffset).toFloat())
                v.offset.y + v.size.height > info.viewportEndOffset ->
                    gridState.scrollBy((v.offset.y + v.size.height - info.viewportEndOffset).toFloat())
            }
        }
    }

    fun cellAt(at: Offset): Int? {
        val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
            at.x >= it.offset.x && at.x < it.offset.x + it.size.width && at.y >= it.offset.y && at.y < it.offset.y + it.size.height
        } ?: return null
        return (rows.list.getOrNull(info.index) as? GridRow.Cell)?.index
    }

    // Long-press drag-select: the dragged range replaces the previous drag range.
    var dragAnchor by remember { mutableIntStateOf(-1) }
    var dragLo by remember { mutableIntStateOf(-1) }
    var dragHi by remember { mutableIntStateOf(-1) }
    var dragAt by remember { mutableStateOf<Offset?>(null) }
    var autoScroll by remember { mutableFloatStateOf(0f) }
    // Set from the long press until release: the release must not also count as a tap on the cell.
    var longPress by remember { mutableStateOf(false) }

    fun dragTo(i: Int) {
        if (dragLo >= 0) for (j in dragLo..dragHi) items.getOrNull(j)?.let { s.selection.remove(it.id) }
        dragLo = minOf(dragAnchor, i)
        dragHi = maxOf(dragAnchor, i)
        for (j in dragLo..dragHi) items.getOrNull(j)?.let { s.selection[it.id] = it }
    }

    LaunchedEffect(autoScroll) {
        if (autoScroll == 0f) return@LaunchedEffect
        while (true) {
            gridState.scrollBy(autoScroll)
            val at = dragAt
            if (dragAnchor >= 0 && at != null) cellAt(at)?.let { dragTo(it) }
            delay(16)
        }
    }

    val zoom = if (!zoomable) Modifier else Modifier
        .pointerInput(s) {
            // Pinch steps the column count. Initial pass + consume, so the grid does not scroll under two fingers.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var acc = 1f
                do {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.changes.count { it.pressed } >= 2) {
                        acc *= ev.calculateZoom()
                        if (acc > 1.25f) {
                            stepColumns(s, -1)
                            acc = 1f
                        } else if (acc < 0.8f) {
                            stepColumns(s, 1)
                            acc = 1f
                        }
                        ev.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (ev.changes.any { it.pressed })
            }
        }
        .pointerInput(s) {
            // Ctrl+wheel resizes the grid instead of scrolling it.
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.type != PointerEventType.Scroll || !ev.keyboardModifiers.isCtrlPressed) continue
                    val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    if (dy != 0f) stepColumns(s, if (dy > 0) 1 else -1)
                    ev.changes.forEach { it.consume() }
                }
            }
        }

    val dragSelect = Modifier.pointerInput(rows) {
        val edge = 64.dp.toPx()
        detectDragGesturesAfterLongPress(
            onDragStart = { at ->
                longPress = true
                val i = cellAt(at)
                if (i != null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    dragAnchor = i
                    dragLo = -1
                    dragTo(i)
                }
            },
            onDragEnd = { longPress = false; dragAnchor = -1; autoScroll = 0f },
            onDragCancel = { longPress = false; dragAnchor = -1; autoScroll = 0f },
        ) { change, _ ->
            change.consume()
            val y = change.position.y
            dragAt = change.position
            autoScroll = when {
                y < edge -> (y - edge) / 4f
                y > size.height - edge -> (y - size.height + edge) / 4f
                else -> 0f
            }
            if (dragAnchor >= 0) cellAt(change.position)?.let { dragTo(it) }
        }
    }

    // Right-edge fast scroll: a vertical drag that starts in the edge strip jumps through the grid; taps pass through.
    var bubble by remember { mutableStateOf<Pair<Float, String>?>(null) }
    val scroller = if (!fastScroll) Modifier else Modifier.pointerInput(rows) {
        val edge = 28.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x < size.width - edge || rows.list.isEmpty()) return@awaitEachGesture
            var dragging = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id }
                if (c == null || !c.pressed) break
                if (!dragging) dragging = abs(c.position.y - down.position.y) > viewConfiguration.touchSlop
                if (dragging) {
                    c.consume()
                    val y = c.position.y.coerceIn(0f, size.height.toFloat())
                    val r = (y / size.height * rows.list.lastIndex).roundToInt()
                    gridState.requestScrollToItem(r)
                    val first = when (val row = rows.list[r]) {
                        is GridRow.Header -> row.items[0]
                        is GridRow.Cell -> row.item
                    }
                    bubble = y to Fmt.monthShort(first.taken)
                }
            }
            bubble = null
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().then(scroller)) {
        val gap = 1.dp
        val cellPx = with(LocalDensity.current) { ((maxWidth - gap * (columns - 1)) / columns).roundToPx() }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize().then(zoom).then(dragSelect),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(
                count = rows.list.size,
                key = { rows.list[it].key },
                contentType = { if (rows.list[it] is GridRow.Header) 0 else 1 },
                span = { if (rows.list[it] is GridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
            ) { i ->
                when (val row = rows.list[i]) {
                    is GridRow.Header -> GroupHeader(s, row, selecting, placesTick)
                    is GridRow.Cell -> GridCell(s, items, row, cellPx, wide, trash, selecting) { input ->
                        if (!longPress) onCellClick(s, items, row.index, input, wide, trash)
                    }
                }
            }
        }
        bubble?.let { (y, label) ->
            val top = with(LocalDensity.current) { y.toDp() } - 22.dp
            Surface(
                Modifier.align(Alignment.TopEnd).offset(y = maxOf(top, 0.dp)).padding(end = 4.dp),
                shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp, topEnd = 4.dp, bottomEnd = 4.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                shadowElevation = 2.dp,
            ) {
                Row(Modifier.padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Box(
                        Modifier.padding(start = 8.dp).size(4.dp, 28.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(s: AppState, row: GridRow.Header, selecting: Boolean, placesTick: Int) {
    val day = row.group as? LocalDate
    val place = remember(row, placesTick) { if (day == null) null else row.items.firstNotNullOfOrNull { Places.place(it) } }
    val today = LocalDate.now()
    // "Hari ini" / "Kemarin" get the date as subtitle (other days already have it as title), plus the EXIF city.
    val date = day?.takeIf { it == today || it == today.minusDays(1) }?.let { shortDay.format(it) }
    val sub = listOfNotNull(date, place).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (selecting) {
            TextButton(onClick = { row.items.forEach { s.selection[it.id] = it } }) {
                Text("Pilih semua")
            }
        } else if (sub.isNotEmpty()) {
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** Selected items when [item] is part of the selection, else just [item]. */
private fun targets(s: AppState, item: MediaItem): List<MediaItem> =
    if (s.selection.contains(item.id)) s.selection.values.toList() else listOf(item)

/** Pointer state at the last press on a cell (wide layout: mouse click focuses, Ctrl toggles, Shift selects a range). */
private class CellInput {
    var mouse = false
    var ctrl = false
    var shift = false
}

@Composable
private fun GridCell(
    s: AppState,
    items: List<MediaItem>,
    row: GridRow.Cell,
    px: Int,
    wide: Boolean,
    trash: Boolean,
    selecting: Boolean,
    onClick: (CellInput) -> Unit,
) {
    val item = row.item
    val index = row.index
    val selected = s.selection.containsKey(item.id)
    val focused by remember(index) { derivedStateOf { FocusState.index == index } }
    val input = remember { CellInput() }
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    val desktop = wide && !trash
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val cs = MaterialTheme.colorScheme

    var mod = Modifier
        .fillMaxWidth()
        .aspectRatio(1f)
        .pointerInput(index, desktop) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.type != PointerEventType.Press) continue
                    input.mouse = ev.changes.firstOrNull()?.type == PointerType.Mouse
                    input.ctrl = ev.keyboardModifiers.isCtrlPressed
                    input.shift = ev.keyboardModifiers.isShiftPressed
                    if (desktop && ev.buttons.isSecondaryPressed) {
                        FocusState.index = index
                        menuAt = ev.changes.first().position
                        ev.changes.forEach { it.consume() }
                    }
                }
            }
        }
    if (desktop) {
        // Mouse drag (touch: long-press) out to other apps such as nFile. Payload = the selection if this cell is in it.
        mod = mod.dragAndDropSource { _ ->
            val dragged = targets(s, item)
            val clip = ClipData(item.name, dragged.map { it.mime }.distinct().toTypedArray(), ClipData.Item(dragged[0].uri))
            dragged.drop(1).forEach { clip.addItem(ClipData.Item(it.uri)) }
            DragAndDropTransferData(clip, flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
        }
    }
    mod = mod.semantics {
        contentDescription = "${if (item.video) "Video" else "Foto"}: ${item.name}, ${Fmt.dayFull(item.taken)}"
        if (selecting) stateDescription = if (selected) "Dipilih" else "Tidak dipilih"
    }.combinedClickable(
        onDoubleClick = if (desktop) ({ s.open(items, index) }) else null,
        onClick = { onClick(input) },
    )

    Box(mod.background(cs.surfaceContainerHigh)) {
        Thumb(item, px, Modifier.fillMaxSize())
        if (item.video) {
            VideoBadge(item.durationMs, Modifier.align(Alignment.BottomStart))
        }
        if (item.mime == "image/jpeg" || item.mime == "image/heic" || item.mime == "image/heif") {
            MotionBadge(item, Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        if (item.favorite) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(3.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(2.dp),
            ) {
                Icon(Icons.Filled.Star, null, Modifier.size(14.dp), tint = Color(0xFFFFD54F))
            }
        }
        if (selecting) {
            if (selected) Box(Modifier.fillMaxSize().background(cs.primary.copy(alpha = 0.35f)))
            SelectionBadge(selected, Modifier.align(Alignment.TopStart).padding(3.dp))
        }
        if (wide && focused) Box(Modifier.matchParentSize().border(3.dp, cs.primary))

        menuAt?.let { at ->
            val tg = targets(s, item)
            fun pick(f: () -> Unit) {
                menuAt = null
                f()
            }
            DropdownMenu(
                expanded = true,
                onDismissRequest = { menuAt = null },
                // The menu is anchored below the cell: lift it to the click point.
                offset = with(density) { DpOffset(at.x.toDp(), (at.y - px).toDp()) },
            ) {
                MenuItem("Buka", Icons.Filled.Image, "Enter") { pick { s.open(items, index) } }
                HorizontalDivider()
                MenuItem(if (tg.all { it.favorite }) "Hapus dari favorit" else "Favorit", Icons.Filled.Star, "F") { pick { toggleFavorite(s, tg) } }
                MenuItem("Bagikan", Icons.Filled.Share, "Ctrl+S") { pick { shareItems(ctx, tg) } }
                MenuItem("Pindah ke folder terkunci", Icons.Filled.Lock, "Ctrl+L") { pick { lockItems(s, tg) } }
                MenuItem("Detail", Icons.Filled.Info, "Alt+Enter") { pick { FocusState.index = index; FocusState.detail = true } }
                HorizontalDivider()
                MenuItem("Pindah ke sampah", Icons.Filled.Delete, "Del", danger = true) { pick { trashItems(s, tg) } }
            }
        }
    }
}

@Composable
private fun MenuItem(text: String, icon: ImageVector, shortcut: String, danger: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    DropdownMenuItem(
        text = { Text(text, color = if (danger) cs.error else Color.Unspecified) },
        onClick = onClick,
        leadingIcon = { Icon(icon, null, tint = if (danger) cs.error else cs.onSurfaceVariant) },
        trailingIcon = { Text(shortcut, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) },
    )
}

private fun onCellClick(s: AppState, items: List<MediaItem>, index: Int, input: CellInput, wide: Boolean, trash: Boolean) {
    val item = items.getOrNull(index) ?: return
    val anchor = FocusState.anchor
    FocusState.index = index
    when {
        wide && input.shift && anchor in items.indices ->
            for (i in minOf(anchor, index)..maxOf(anchor, index)) s.selection[items[i].id] = items[i]
        trash || s.selection.isNotEmpty() || (wide && input.ctrl) -> {
            if (s.selection.remove(item.id) == null) s.selection[item.id] = item
            FocusState.anchor = index
        }
        wide && input.mouse -> FocusState.anchor = index // desktop: click focuses, double-click opens
        else -> s.open(items, index)
    }
}

@Composable
internal fun VideoBadge(durationMs: Long, modifier: Modifier = Modifier) {
    Row(
        modifier.background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.PlayArrow, null, Modifier.size(12.dp), tint = Color.White)
        Text(Fmt.duration(durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
internal fun SelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    if (selected) {
        Box(modifier.size(20.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = cs.primary)
        }
    } else {
        Box(modifier.size(20.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.RadioButtonUnchecked, null, Modifier.size(20.dp), tint = Color.White)
        }
    }
}

@Composable
private fun MotionBadge(item: MediaItem, modifier: Modifier = Modifier) {
    val cr = LocalContext.current.contentResolver
    val motion by produceState(false, item.id, item.size) {
        value = runCatching { MotionPhoto.isMotion(cr, item) }.getOrDefault(false)
    }
    if (motion) {
        Box(modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(2.dp)) {
            Icon(Icons.Filled.MotionPhotosOn, null, Modifier.size(14.dp), tint = Color.White)
        }
    }
}

/** Screen 1: timeline tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(s: AppState, modifier: Modifier = Modifier) {
    val activity = s.activity
    val wide = s.wide
    var chip by rememberSaveable { mutableIntStateOf(0) }
    // Wide layout has Video / Favorit in the sidebar instead of chips.
    val filter = if (wide) 0 else chip
    val items = remember(s.all, filter) {
        when (filter) {
            1 -> s.all.filter { it.video }
            2 -> s.all.filter { it.favorite }
            else -> s.all
        }
    }
    var hintDismissed by remember { mutableStateOf(s.prefs.manageHintDismissed) }

    Column(modifier.fillMaxSize()) {
        if (s.selection.isNotEmpty()) {
            SelectionTopBar(s, items)
        } else if (!wide) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("Foto") },
                actions = {
                    s.availableUpdate?.let {
                        IconButton(onClick = { s.checkForUpdates(manual = true) }) {
                            Icon(Icons.Filled.SystemUpdate, "Pembaruan tersedia", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    IconButton(onClick = {
                        val steps = stepsOf(s)
                        setColumns(s, steps[(steps.indexOf(columnsOf(s)) + 1) % steps.size])
                    }) { Icon(Icons.Filled.GridView, "Ukuran grid") }
                },
            )
        }
        if (activity.access == Access.Partial) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("nGallery hanya menampilkan foto yang dipilih", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { activity.requestMedia() }) { Text("Pilih foto lagi") }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 31 && !activity.canManageMedia && !hintDismissed) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Aktifkan Kelola media agar hapus, sampah, dan favorit jalan tanpa dialog sistem",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { activity.requestManageMedia() }) { Text("Aktifkan") }
                    IconButton(onClick = { s.prefs.manageHintDismissed = true; hintDismissed = true }) {
                        Icon(Icons.Filled.Close, "Tutup", Modifier.size(18.dp))
                    }
                }
            }
        }
        if (!wide) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = chip == 0, onClick = { chip = 0 }, label = { Text("Semua") })
                FilterChip(
                    selected = chip == 1,
                    onClick = { chip = 1 },
                    label = { Text("Video") },
                    leadingIcon = { Icon(Icons.Filled.Movie, null, Modifier.size(16.dp)) },
                )
                FilterChip(
                    selected = chip == 2,
                    onClick = { chip = 2 },
                    label = { Text("Favorit") },
                    leadingIcon = { Icon(Icons.Filled.Star, null, Modifier.size(16.dp)) },
                )
                // No HDR chip: MediaStore has no HDR/gainmap column (checked up to API 37); probing every file is too slow.
            }
        }
        Box(Modifier.weight(1f)) {
            when {
                !s.loaded -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                items.isEmpty() -> Text("Tidak ada foto", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> MediaGrid(s, items)
            }
        }
    }
}
