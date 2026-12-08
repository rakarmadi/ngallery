package dev.raka.ngallery.ui

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.Screen
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.Thumb
import dev.raka.ngallery.vault.Backup
import dev.raka.ngallery.vault.PinResult
import dev.raka.ngallery.vault.Vault
import dev.raka.ngallery.vault.VaultDataSource
import dev.raka.ngallery.vault.VaultItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** FLAG_SECURE: no screenshots, blank thumbnail in Recent apps. */
@Composable
private fun SecureWindow(activity: Activity) {
    DisposableEffect(Unit) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
fun VaultScreen(s: AppState) {
    val v = s.vault
    SecureWindow(s.activity)
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { v.clearShared() } }
    var onboarding by remember { mutableStateOf(!v.setUp) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            v.stateCorrupt -> Column(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp)) {
                IconButton({ s.onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                Text("Data folder terkunci tidak dapat dibaca", style = MaterialTheme.typography.headlineSmall)
                Text("Jangan hapus data aplikasi atau buat ulang folder. Simpan data perangkat dan gunakan backup .ngv jika tersedia.", Modifier.padding(top = 12.dp))
            }
            onboarding -> VaultSetup(s) { onboarding = false }
            !v.unlocked -> VaultUnlock(s, Modifier.fillMaxSize())
            else -> VaultContents(s)
        }
    }
}

// --- setup (mockup 8) -----------------------------------------------------------------------------------------------

private enum class SetupStage { Intro, Create, Confirm, Bio }

@Composable
private fun VaultSetup(s: AppState, onFinish: () -> Unit) {
    val v = s.vault
    var stage by remember { mutableStateOf(SetupStage.Intro) }
    var first by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler { if (stage == SetupStage.Intro || stage == SetupStage.Bio) { if (stage == SetupStage.Bio) onFinish(); s.onBack() } else stage = SetupStage.Intro }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp)) {
        when (stage) {
            SetupStage.Intro -> {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    IconButton({ s.onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                    Logo(Icons.Filled.Lock)
                    Text("Folder terkunci", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Foto dan video di sini dienkripsi dan disembunyikan dari aplikasi lain.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 20.dp),
                    )
                    Perm(Icons.Filled.Lock, "PIN khusus nGallery", "Terpisah dari PIN HP. Orang yang tahu PIN HP-mu tetap tidak bisa membuka folder ini. Sidik jari bisa jadi jalan pintas.")
                    Perm(Icons.Filled.VisibilityOff, "Tersembunyi dari aplikasi lain", "Tidak tampil di aplikasi galeri lain, aplikasi pesan, atau pengelola file.")
                    Perm(Icons.Filled.Warning, "Backup manual", "Uninstall, hapus data app, reset HP, atau lupa PIN = isi hilang. Ekspor backup .ngv secara berkala.", warn = true)
                }
                Button(
                    { stage = SetupStage.Create; msg = "Jangan pakai PIN yang sama dengan PIN HP." },
                    Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp),
                ) { Text("Siapkan") }
            }
            SetupStage.Create, SetupStage.Confirm -> {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    PinPad(
                        onDone = { p ->
                            if (stage == SetupStage.Create) {
                                first = p; msg = "Ketik sekali lagi untuk konfirmasi."; stage = SetupStage.Confirm
                            } else if (p != first) {
                                first = ""; msg = "PIN tidak sama. Ulangi dari awal."; stage = SetupStage.Create
                            } else {
                                busy = true
                                scope.launch {
                                    val chars = p.toCharArray()
                                    try {
                                        withContext(Dispatchers.Default) { v.createPin(chars) }
                                    } finally {
                                        chars.fill(' ')
                                    }
                                    busy = false
                                    if (biometricAvailable(s.activity)) stage = SetupStage.Bio else onFinish()
                                }
                            }
                        },
                        title = if (stage == SetupStage.Create) "Buat PIN nGallery" else "Ulangi PIN",
                        message = if (busy) "Menyiapkan…" else msg,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            SetupStage.Bio -> {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Logo(Icons.Filled.Fingerprint)
                    Text("Buka dengan sidik jari?", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Sidik jari jadi jalan pintas. PIN nGallery tetap bisa dipakai. Kalau ada sidik jari baru di Settings, fitur ini mati otomatis.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onFinish, Modifier.weight(1f)) { Text("Lewati") }
                    Button({ enrollBio(s, onFinish) }, Modifier.weight(1f)) { Text("Aktifkan") }
                }
            }
        }
    }
}

private fun enrollBio(s: AppState, after: () -> Unit) {
    val c = runCatching { s.vault.bioEnrollCipher() }.getOrElse { s.snack("Sidik jari tidak tersedia."); after(); return }
    authenticate(s.activity, c, "Aktifkan sidik jari") { ok ->
        if (ok != null) {
            s.vault.enableBio(ok)
            s.snack("Sidik jari aktif")
        }
        after()
    }
}

@Composable
private fun Logo(icon: ImageVector) {
    Icon(icon, null, Modifier.padding(vertical = 16.dp).size(36.dp), tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Perm(icon: ImageVector, title: String, text: String, warn: Boolean = false) {
    HorizontalDivider()
    Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val c = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        Icon(icon, null, Modifier.padding(top = 2.dp).size(24.dp), tint = c)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --- unlock (mockup 9) ----------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultUnlock(s: AppState, modifier: Modifier, compact: Boolean = false) {
    val v = s.vault
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val waitMs by produceState(v.remainingWaitMs(), v.waitUntil) {
        value = v.remainingWaitMs()
        while (value > 0L) { delay(1000); value = v.remainingWaitMs() }
    }
    val waiting = waitMs > 0L
    val bio = v.bioEnabled && biometricAvailable(s.activity)
    fun fingerprint() {
        val c = v.bioUnlockCipher() ?: run { s.snack("Sidik jari berubah. Masuk pakai PIN lalu aktifkan lagi."); return }
        authenticate(s.activity, c, "Buka folder terkunci") { ok -> if (ok != null && !v.unlockWithBio(ok)) s.snack("Gagal membuka dengan sidik jari") }
    }
    LaunchedEffect(Unit) { if (bio && !waiting) fingerprint() }

    val pad: @Composable () -> Unit = {
        PinPad(
            onDone = { p ->
                busy = true
                scope.launch {
                    val chars = p.toCharArray()
                    val r = try {
                        withContext(Dispatchers.Default) { v.unlockWithPin(chars) }
                    } finally {
                        chars.fill(' ')
                    }
                    busy = false
                    msg = when (r) {
                        PinResult.Ok -> null
                        is PinResult.Wrong -> "PIN salah. ${r.leftBeforeWait} percobaan lagi sebelum jeda."
                        is PinResult.Wait -> null
                        is PinResult.Error -> r.message
                    }
                }
            },
            title = "Masukkan PIN nGallery",
            message = when {
                waiting -> "Terlalu banyak salah. Coba lagi dalam ${Fmt.duration(waitMs + 999)}."
                busy -> "Memeriksa…"
                else -> msg ?: "Salah 5 kali = tunggu 30 detik"
            },
            enabled = !busy && !waiting,
            onFingerprint = if (bio && !waiting) ({ fingerprint() }) else null,
        )
    }

    if (compact) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) { pad() }
    } else {
        Scaffold(
            modifier = modifier,
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton({ s.onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
                    title = { Text("Folder terkunci") },
                )
            },
        ) { ip ->
            Column(
                Modifier.fillMaxSize().padding(ip).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { pad() }
        }
    }
}

// --- contents (mockup 10) -------------------------------------------------------------------------------------------

private enum class Page { Grid, Picker, Export, ChangePin }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultContents(s: AppState) {
    val v = s.vault
    var page by remember { mutableStateOf(Page.Grid) }
    val selected = remember { mutableStateMapOf<String, VaultItem>() }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<List<VaultItem>?>(null) }
    var confirmShare by remember { mutableStateOf<List<VaultItem>?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }

    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { v.release() }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        v.release()
        importUri = uri
    }
    val ops = remember { VaultOps(s, shareLauncher::launch) }

    when (page) {
        Page.Picker -> return VaultPicker(s) { page = Page.Grid }
        Page.Export -> return VaultExport(s) { page = Page.Grid }
        Page.ChangePin -> return ChangePin(s) { page = Page.Grid }
        Page.Grid -> Unit
    }
    viewing?.let { i -> return VaultViewer(s, ops, i) { viewing = null } }

    BackHandler(selected.isNotEmpty()) { selected.clear() }
    val items = v.items
    Scaffold(
        snackbarHost = { SnackbarHost(s.snackbar) },
        topBar = {
            if (selected.isNotEmpty()) {
                TopAppBar(
                    navigationIcon = { IconButton({ selected.clear() }) { Icon(Icons.Filled.Close, "Batal") } },
                    title = {
                        Column {
                            Text("${Fmt.count(selected.size)} dipilih", style = MaterialTheme.typography.titleMedium)
                            Text(
                                Fmt.size(selected.values.sumOf { it.meta.size }),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = { IconButton({ items.forEach { selected[it.id] = it } }) { Icon(Icons.Filled.SelectAll, "Pilih semua") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
            } else {
                TopAppBar(
                    navigationIcon = { IconButton({ s.onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
                    title = {
                        Column {
                            Text("Folder terkunci")
                            Text("${Fmt.count(items.size)} item · ${Fmt.size(v.totalSize)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        IconButton({ page = Page.Picker }) { Icon(Icons.Filled.Add, "Tambah") }
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Lainnya") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Ekspor backup") }, { menu = false; page = Page.Export })
                            DropdownMenuItem({ Text("Pulihkan dari backup") }, {
                                menu = false
                                v.hold()
                                runCatching { importLauncher.launch(arrayOf("application/octet-stream", "*/*")) }
                                    .onFailure { v.release(); s.snack("Tidak ada pemilih file") }
                            })
                            DropdownMenuItem({ Text("Ganti PIN") }, { menu = false; page = Page.ChangePin })
                            if (biometricAvailable(s.activity)) {
                                DropdownMenuItem(
                                    { Text(if (v.bioEnabled) "Matikan sidik jari" else "Aktifkan sidik jari") },
                                    { menu = false; if (v.bioEnabled) v.disableBio() else enrollBio(s) {} },
                                )
                            }
                            DropdownMenuItem({ Text("Kunci sekarang") }, { menu = false; v.lock() })
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (selected.isNotEmpty()) {
                val list = selected.values.toList()
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        Action(Icons.Filled.LockOpen, "Keluarkan") { ops.moveOut(list); selected.clear() }
                        Action(Icons.Filled.Share, "Bagikan") { confirmShare = list }
                        Action(Icons.Filled.Delete, "Hapus", danger = true) { confirmDelete = list }
                    }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (items.isNotEmpty() && v.notBackedUp > 0) BackupBanner(v) { page = Page.Export }
            if (items.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("Belum ada item.\nTekan + atau pilih foto di galeri lalu \"Kunci\".", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                val groups = remember(items) { items.groupBy { Fmt.month(it.meta.taken) } }
                LazyVerticalGrid(GridCells.Adaptive(96.dp), horizontalArrangement = Arrangement.spacedBy(1.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    groups.forEach { (month, list) ->
                        item(key = "h$month", span = { GridItemSpan(maxLineSpan) }) {
                            Text(month, Modifier.padding(16.dp, 14.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        items(list, key = { it.id }) { item ->
                            val sel = item.id in selected
                            VaultTile(
                                v, item, sel, selecting = selected.isNotEmpty(),
                                onClick = {
                                    if (selected.isNotEmpty()) { if (sel) selected.remove(item.id) else selected[item.id] = item }
                                    else viewing = items.indexOf(item)
                                },
                                onLongClick = { selected[item.id] = item },
                            )
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { list ->
        AlertDialog(
            { confirmDelete = null },
            confirmButton = { TextButton({ list.forEach { v.delete(it.id) }; selected.clear(); confirmDelete = null }) { Text("Hapus permanen", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("Batal") } },
            title = { Text("Hapus ${Fmt.count(list.size)} item?") },
            text = { Text("Item dihapus permanen. Folder terkunci tidak punya sampah, jadi item tidak bisa dipulihkan kecuali ada di backup .ngv.") },
        )
    }
    confirmShare?.let { list ->
        AlertDialog(
            { confirmShare = null },
            confirmButton = { TextButton({ ops.share(list); selected.clear(); confirmShare = null }) { Text("Bagikan") } },
            dismissButton = { TextButton({ confirmShare = null }) { Text("Batal") } },
            title = { Text("Bagikan ${Fmt.count(list.size)} item?") },
            text = { Text("File didekripsi sementara supaya aplikasi tujuan bisa membacanya. Salinan sementara dihapus saat folder terkunci lagi.") },
        )
    }
    importUri?.let { uri -> ImportDialog(s, uri) { importUri = null } }
}

@Composable
private fun BackupBanner(v: Vault, onExport: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(12.dp, 4.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
            Column {
                Text("${Fmt.count(v.notBackedUp)} item belum masuk backup", fontWeight = FontWeight.SemiBold)
                val last = if (v.lastExport == 0L) "Belum pernah di-backup."
                else "Backup terakhir ${TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - v.lastExport)} hari lalu."
                Text(last, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onExport, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text("Ekspor sekarang")
                }
            }
        }
    }
}

@Composable
private fun VaultTile(v: Vault, item: VaultItem, selected: Boolean, selecting: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, item.id) { value = withContext(Dispatchers.IO) { v.thumbnail(item.id) } }
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.aspectRatio(1f).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .background(cs.surfaceContainerHigh),
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (item.meta.video) {
            VideoBadge(item.meta.durationMs, Modifier.align(Alignment.BottomStart))
        }
        if (selecting) {
            if (selected) Box(Modifier.fillMaxSize().background(cs.primary.copy(alpha = 0.35f)))
            SelectionBadge(selected, Modifier.align(Alignment.TopStart).padding(3.dp))
        }
    }
}

/** Long-running vault operations bound to the app scope (they continue if the screen changes). */
private class VaultOps(private val s: AppState, private val launch: (Intent) -> Unit) {
    private val v = s.vault

    fun moveOut(list: List<VaultItem>) {
        s.scope.launch {
            var n = 0
            for (item in list) {
                runCatching { v.moveOut(s.activity.contentResolver, item); n++ }
                    .onFailure { s.snack("Gagal mengeluarkan ${item.meta.name}") }
            }
            if (n > 0) s.snack("${Fmt.count(n)} item dikeluarkan ke galeri")
        }
    }

    fun share(list: List<VaultItem>) {
        s.scope.launch {
            val files = runCatching { list.map { v.decryptForShare(it) } }.getOrElse { s.snack("Gagal menyiapkan file"); return@launch }
            val auth = "${s.activity.packageName}.files"
            val uris = ArrayList(files.map { FileProvider.getUriForFile(s.activity, auth, it) })
            val mime = list.map { it.meta.mime }.distinct().singleOrNull() ?: if (list.all { it.meta.video }) "video/*" else if (list.none { it.meta.video }) "image/*" else "*/*"
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            send.type = mime
            send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            v.hold()
            runCatching { launch(Intent.createChooser(send, null)) }
                .onFailure { v.release(); s.snack("Tidak ada aplikasi untuk berbagi") }
        }
    }

    fun delete(item: VaultItem) = v.delete(item.id)
}

// --- picker ("+") ---------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultPicker(s: AppState, onClose: () -> Unit) {
    val picked = remember { mutableStateMapOf<Long, MediaItem>() }
    val cs = MaterialTheme.colorScheme
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClose) { Icon(Icons.Filled.Close, "Batal") } },
                title = { Text(if (picked.isEmpty()) "Pilih item" else "${Fmt.count(picked.size)} dipilih") },
                actions = {
                    TextButton({ s.moveToVault = s.all.filter { it.id in picked }; onClose() }, enabled = picked.isNotEmpty()) { Text("Pindahkan") }
                },
            )
        },
    ) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.padding(pad), horizontalArrangement = Arrangement.spacedBy(1.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            items(s.all, key = { it.id }) { item ->
                val sel = item.id in picked
                Box(Modifier.aspectRatio(1f).clickable { if (sel) picked.remove(item.id) else picked[item.id] = item }) {
                    Thumb(item, 256, Modifier.fillMaxSize())
                    if (sel) Box(Modifier.fillMaxSize().background(cs.primary.copy(alpha = 0.35f)))
                    SelectionBadge(sel, Modifier.align(Alignment.TopStart).padding(3.dp))
                }
            }
        }
    }
}

// --- viewer ---------------------------------------------------------------------------------------------------------

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VaultViewer(s: AppState, ops: VaultOps, start: Int, onClose: () -> Unit) {
    val v = s.vault
    val items = v.items
    if (items.isEmpty()) return onClose()
    val pager = rememberPagerState(start.coerceIn(0, items.lastIndex)) { items.size }
    var playing by remember { mutableStateOf<VaultItem?>(null) }
    var chrome by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    val factory = remember { VaultDataSource.Factory(v) }
    BackHandler(onBack = onClose)
    ImmersiveBars(s.activity.window, chrome && playing == null)

    playing?.let { item ->
        return VideoPlayer(
            s, VaultDataSource.uri(item.id), item.meta.name, Fmt.dateTime(item.meta.taken),
            onBack = { playing = null }, dataSource = factory,
        )
    }
    val current = items.getOrNull(pager.currentPage)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { items.getOrNull(it)?.id ?: it }) { i ->
            val item = items.getOrNull(i) ?: return@HorizontalPager
            if (item.meta.video) {
                Box(Modifier.fillMaxSize().clickable { chrome = !chrome }, contentAlignment = Alignment.Center) {
                    val bmp by produceState<Bitmap?>(null, item.id) { value = withContext(Dispatchers.IO) { v.thumbnail(item.id) } }
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconButton({ playing = item }, Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = .45f))) {
                            Icon(Icons.Filled.PlayArrow, "Putar", Modifier.size(44.dp), tint = Color.White)
                        }
                        Text(
                            Fmt.duration(item.meta.durationMs),
                            Modifier.clip(CircleShape).background(Color.Black.copy(alpha = .45f)).padding(horizontal = 10.dp, vertical = 4.dp),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            } else {
                ZoomableVaultImage(v, item) { chrome = !chrome }
            }
        }
        if (chrome && current != null) {
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .6f), Color.Transparent)))
                    .statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Color.White) }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(current.meta.name, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Fmt.dateTime(current.meta.taken) + " · " + Fmt.size(current.meta.size), color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = .55f)).navigationBarsPadding().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                ViewerAction(Icons.Filled.LockOpen, "Keluarkan") { ops.moveOut(listOf(current)) }
                ViewerAction(Icons.Filled.Share, "Bagikan") { ops.share(listOf(current)) }
                ViewerAction(Icons.Filled.Delete, "Hapus") { confirmDelete = true }
            }
        }
    }
    if (confirmDelete && current != null) {
        AlertDialog(
            { confirmDelete = false },
            confirmButton = { TextButton({ ops.delete(current); confirmDelete = false }) { Text("Hapus permanen", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Batal") } },
            title = { Text("Hapus item ini?") },
            text = { Text("Dihapus permanen. Tidak ada sampah untuk folder terkunci.") },
        )
    }
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(8.dp, 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Color.White)
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

private const val MAX_IN_MEMORY_VAULT_IMAGE = 16L * 1024 * 1024

/**
 * Decodes a vault photo sampled to ≤ 4096 px. Small files use ImageDecoder (and zero the temporary buffer);
 * very large photos stream through BitmapFactory so giant files never OOM the heap.
 */
@Composable
private fun ZoomableVaultImage(v: Vault, item: VaultItem, onTap: () -> Unit) {
    val bmp by produceState<Bitmap?>(v.cachedThumbnail(item.id), item.id) {
        if (value == null) value = withContext(Dispatchers.IO) { v.thumbnail(item.id) }
        withContext(Dispatchers.IO) {
            runCatching {
                if (item.meta.size in 1..MAX_IN_MEMORY_VAULT_IMAGE) {
                    val bytes = v.reader(item.id).use { it.stream().readBytes() }
                    try {
                        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
                            var sample = 1
                            while (maxOf(info.size.width, info.size.height) / sample > 4096) sample *= 2
                            d.setTargetSampleSize(sample)
                        }
                    } finally {
                        bytes.fill(0)
                    }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    v.reader(item.id).use { BitmapFactory.decodeStream(it.stream(), null, bounds) }
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val raw = v.reader(item.id).use { BitmapFactory.decodeStream(it.stream(), null, opts) } ?: return@runCatching null
                    val ori = runCatching {
                        v.reader(item.id).use { ExifInterface(it.stream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                    applyExifOrientation(raw, ori)
                }
            }.getOrNull()
        }?.let { value = it }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(item.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent()
                        // Only take the gesture when zooming (2 fingers) or already zoomed; otherwise the pager swipes.
                        if (e.changes.size > 1 || scale > 1f) {
                            scale = (scale * e.calculateZoom()).coerceIn(1f, 8f)
                            val maxX = size.width * (scale - 1) / 2
                            val maxY = size.height * (scale - 1) / 2
                            val o = offset + e.calculatePan()
                            offset = if (scale == 1f) Offset.Zero else Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
                            e.changes.forEach { it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(item.id) {
                detectTapGestures(onTap = { onTap() }, onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 3f })
            },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let {
            Image(
                it.asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

private fun applyExifOrientation(bmp: Bitmap, ori: Int): Bitmap {
    val m = Matrix()
    when (ori) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(270f)
        else -> return bmp
    }
    val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    if (rotated !== bmp) bmp.recycle()
    return rotated
}

// --- change PIN -----------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangePin(s: AppState, onClose: () -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>("Jangan pakai PIN yang sama dengan PIN HP.") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
                title = { Text("Ganti PIN") },
            )
        },
    ) { ip ->
        Column(
            Modifier.fillMaxSize().padding(ip).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            PinPad(
                onDone = { p ->
                    val f = first
                    when {
                        f == null -> { first = p; msg = "Ketik sekali lagi." }
                        f != p -> { first = null; msg = "PIN tidak sama. Ulangi." }
                        else -> {
                            busy = true
                            scope.launch {
                                val chars = p.toCharArray()
                                try {
                                    withContext(Dispatchers.Default) { s.vault.changePin(chars) }
                                } finally {
                                    chars.fill(' ')
                                }
                                s.snack("PIN diganti")
                                onClose()
                            }
                        }
                    }
                },
                title = if (first == null) "PIN baru" else "Ulangi PIN baru",
                message = if (busy) "Menyimpan…" else msg,
                enabled = !busy,
            )
        }
    }
}

// --- backup (mockup 12) ---------------------------------------------------------------------------------------------

private class Progress {
    var done by mutableStateOf(0L)
    var total by mutableStateOf(0L)
    var started by mutableStateOf(0L)
    var job by mutableStateOf<Job?>(null)
    val running get() = job != null

    fun speedText(): String {
        val secs = (System.currentTimeMillis() - started) / 1000.0
        if (secs < 1 || done == 0L) return ""
        val bps = done / secs
        val eta = ((total - done) / bps).toLong()
        return "${Fmt.size(bps.toLong())}/s · sisa ~${Fmt.duration(eta * 1000)}"
    }
}

private fun strength(p: String): String? {
    if (p.isEmpty()) return null
    if (p.length < 10) return "Minimal 10 karakter"
    val kinds = listOf(p.any { it.isLowerCase() }, p.any { it.isUpperCase() }, p.any { it.isDigit() }, p.any { !it.isLetterOrDigit() }).count { it }
    return when {
        p.length >= 14 && kinds >= 2 || p.length >= 20 -> "Kuat · ${p.length} karakter"
        else -> "Cukup · ${p.length} karakter"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultExport(s: AppState, onClose: () -> Unit) {
    val v = s.vault
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val progress = remember { Progress() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        v.release()
        if (uri == null) return@rememberLauncherForActivityResult
        progress.total = v.totalSize
        progress.done = 0
        progress.started = System.currentTimeMillis()
        val password = pw.toCharArray()
        progress.job = s.scope.launch {
            try {
                s.activity.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
                    var last = 0L
                    v.exportBackup(out.buffered(1 shl 20), password) { b ->
                        if (b - last >= 131_072L || b >= progress.total) {
                            last = b
                            s.scope.launch { progress.done = b }
                        }
                    }
                }
                s.snack("Backup selesai: ${Fmt.count(v.items.size)} item")
                onClose()
            } catch (e: Throwable) {
                runCatching { android.provider.DocumentsContract.deleteDocument(s.activity.contentResolver, uri) }
                if (e !is CancellationException) s.snack("Backup gagal: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                password.fill(' ')
                progress.job = null
            }
        }
    }
    BackHandler { progress.job?.cancel(); onClose() }
    val ok = pw.length >= 10 && pw == pw2
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton({ progress.job?.cancel(); onClose() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
                title = { Column { Text("Ekspor backup"); Text("${Fmt.count(v.items.size)} item · ${Fmt.size(v.totalSize)}", style = MaterialTheme.typography.bodySmall) } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).imePadding().padding(horizontal = 20.dp, vertical = 12.dp).fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Password backup terpisah dari PIN. Password ini tidak disimpan di HP. Lupa password = backup tidak bisa dibuka.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(
                    pw, { pw = it }, Modifier.fillMaxWidth(), label = { Text("Password backup") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { strength(pw)?.let { Text(it) } }, isError = pw.isNotEmpty() && pw.length < 10, enabled = !progress.running,
                )
                OutlinedTextField(
                    pw2, { pw2 = it }, Modifier.fillMaxWidth(), label = { Text("Ulangi password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { if (pw2.isNotEmpty() && pw2 != pw) Text("Password tidak sama") }, isError = pw2.isNotEmpty() && pw2 != pw, enabled = !progress.running,
                )
                if (progress.running) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.padding(16.dp)) {
                            val f = if (progress.total > 0) progress.done.toFloat() / progress.total else 0f
                            Row { Text("Mengekspor…", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text("${(f * 100).toInt()}%") }
                            LinearProgressIndicator({ f }, Modifier.fillMaxWidth().padding(vertical = 10.dp))
                            Text("${Fmt.size(progress.done)} / ${Fmt.size(progress.total)} · ${progress.speedText()}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (progress.running) {
                TextButton({ progress.job?.cancel() }, Modifier.fillMaxWidth()) { Text("Batalkan") }
            } else {
                Button(
                    {
                        v.hold()
                        runCatching { launcher.launch("ngallery-terkunci-${LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)}.ngv") }
                            .onFailure { v.release(); s.snack("Tidak ada pemilih file") }
                    },
                    Modifier.fillMaxWidth().height(48.dp), enabled = ok && v.items.isNotEmpty(),
                ) { Text("Pilih lokasi lalu ekspor") }
            }
        }
    }
}

@Composable
private fun ImportDialog(s: AppState, uri: Uri, onClose: () -> Unit) {
    val v = s.vault
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val progress = remember { Progress() }
    AlertDialog(
        { if (!progress.running) onClose() },
        title = { Text("Pulihkan dari backup") },
        text = {
            Column {
                if (progress.running) {
                    Text("Memulihkan… ${Fmt.size(progress.done)}")
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
                } else {
                    Text("Item dari backup digabung ke folder terkunci. Duplikat dilewati.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        pw, { pw = it; error = null }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Password backup") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), isError = error != null, supportingText = { error?.let { Text(it) } },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                {
                    val password = pw.toCharArray()
                    progress.job = s.scope.launch {
                        try {
                            var last = 0L
                            val (added, skipped) = s.activity.contentResolver.openInputStream(uri)!!.use {
                                v.importBackup(it, password) { b ->
                                    if (b - last >= 131_072L) {
                                        last = b
                                        s.scope.launch { progress.done = b }
                                    }
                                }
                            }
                            s.snack("${Fmt.count(added)} item dipulihkan" + if (skipped > 0) ", ${Fmt.count(skipped)} duplikat dilewati" else "")
                            onClose()
                        } catch (_: Backup.WrongPassword) {
                            error = "Password salah"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            error = "Backup rusak atau tidak bisa dibaca (${e.message ?: e.javaClass.simpleName})"
                        } finally {
                            password.fill(' ')
                            progress.job = null
                        }
                    }
                },
                enabled = pw.isNotEmpty() && !progress.running,
            ) { Text("Pulihkan") }
        },
        dismissButton = { TextButton({ progress.job?.cancel(); onClose() }) { Text("Batal") } },
    )
}

// --- move in (mockup 11) --------------------------------------------------------------------------------------------

@Composable
fun MoveToVaultDialog(s: AppState, items: List<MediaItem>) {
    val v = s.vault
    if (!v.setUp) {
        LaunchedEffect(Unit) {
            s.moveToVault = null
            s.push(Screen.Vault)
            s.snack("Siapkan folder terkunci dulu, lalu pilih item lagi.")
        }
        return
    }
    val total = remember(items) { items.sumOf { it.size } }
    var index by remember { mutableStateOf(0) }
    var bytes by remember { mutableStateOf(0L) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun close() { s.moveToVault = null }

    Dialog(
        { if (job == null) close() },
        DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.padding(24.dp).widthIn(max = 420.dp).fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
            if (v.stateCorrupt) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                    Text("Data folder terkunci tidak dapat dibaca. Jangan hapus data aplikasi; gunakan backup .ngv jika tersedia.")
                    TextButton(::close) { Text("Tutup") }
                }
                return@Surface
            }
            if (!v.unlocked) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    VaultUnlock(s, Modifier.fillMaxWidth(), compact = true)
                    TextButton(::close) { Text("Batal") }
                }
                return@Surface
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                Text("Pindah ke folder terkunci?", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${Fmt.count(items.size)} item (${Fmt.size(total)}) dienkripsi lalu dihapus dari galeri. Item tidak terlihat lagi di aplikasi lain.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(Modifier.padding(top = 14.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                        Text("Item ini belum masuk backup .ngv. Tanpa backup, uninstall nGallery atau lupa PIN = item hilang permanen.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (job != null) {
                    LinearProgressIndicator({ if (total > 0) bytes.toFloat() / total else 0f }, Modifier.fillMaxWidth().padding(top = 14.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text("Mengenkripsi ${Fmt.count(index + 1)} dari ${Fmt.count(items.size)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text("${Fmt.size(bytes)} / ${Fmt.size(total)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ job?.cancel() ?: close() }) { Text("Batal") }
                    Button(
                        {
                            job = s.scope.launch {
                                val added = ArrayList<VaultItem>()
                                try {
                                    for ((i, item) in items.withIndex()) {
                                        index = i
                                        added += v.add(s.activity.contentResolver, item)
                                        bytes += item.size
                                    }
                                } catch (e: Throwable) {
                                    // All or nothing: drop this batch's vault copies, originals were never touched.
                                    added.forEach { v.delete(it.id) }
                                    if (e !is CancellationException) s.snack("Gagal: ${e.message ?: e.javaClass.simpleName}. File asli tetap ada.")
                                    job = null
                                    close()
                                    return@launch
                                }
                                val deleted = runCatching { s.request(s.repo.deleteRequest(items.map { it.uri })) }.getOrDefault(false)
                                s.snack(if (deleted) "${Fmt.count(items.size)} item dipindahkan ke folder terkunci" else "Disalin ke folder terkunci, file asli tidak dihapus")
                                s.selection.clear()
                                job = null
                                close()
                            }
                        },
                        enabled = job == null,
                    ) { Text("Pindahkan") }
                }
            }
        }
    }
}
