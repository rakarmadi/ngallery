package dev.raka.ngallery.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ContentResolver
import android.content.ContentUris
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.ContentFrame
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.media3.common.MediaItem as ExoMediaItem

private val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/**
 * Screen 6. Tap = controls, double-tap left/right = ∓10 s, hold = 2×, vertical drag right/left = volume/brightness.
 * [dataSource] non-null = locked folder (decrypting source): no PiP, since the vault has to lock once the app leaves
 * the screen, and its SAF picker is wrapped in vault.hold()/release().
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    s: AppState,
    uri: Uri,
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    dataSource: DataSource.Factory? = null,
) {
    val activity = s.activity
    val window = activity.window
    val back by rememberUpdatedState(onBack)
    val vault = dataSource != null
    val player = remember(uri, dataSource) {
        val b = ExoPlayer.Builder(activity)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
        // DefaultDataSource routes content:// (picked subtitles) itself and every other scheme to the vault source.
        if (dataSource != null) b.setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(activity, dataSource)))
        b.build()
    }
    DisposableEffect(player) { onDispose { player.release() } }

    var playing by remember { mutableStateOf(false) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    var hdr by remember { mutableStateOf(false) }
    var formatLabel by remember { mutableStateOf("") }
    var cues by remember { mutableStateOf("") }
    var hasText by remember { mutableStateOf(false) }
    var textOn by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var controls by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf<String?>(null) } // "speed" / "sub"
    var holding by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var inPip by remember { mutableStateOf(activity.isInPictureInPictureMode) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }

            override fun onTracksChanged(tracks: Tracks) {
                val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                val f = group?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } }
                val transfer = f?.colorInfo?.colorTransfer ?: 0
                hdr = transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG
                formatLabel = f?.let { videoLabel(it.width, it.height, it.sampleMimeType, transfer) } ?: ""
                hasText = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
                textOn = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
            }

            override fun onCues(cueGroup: CueGroup) {
                cues = cueGroup.cues.mapNotNull { it.text }.joinToString("\n")
            }

            override fun onPlayerError(error: PlaybackException) {
                s.snack("Video tidak bisa diputar")
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player) {
        val side = if (vault) null else withContext(Dispatchers.IO) { sidecarSubtitle(activity.contentResolver, uri) }
        player.setMediaItem(exoItem(uri, side))
        player.prepare()
        player.play()
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            delay(250)
        }
    }

    // The SAF picker stops the activity, which pauses playback (ON_STOP below); resume afterwards.
    var resumeAfterPick by remember { mutableStateOf(false) }
    val pickSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (vault) s.vault.release()
        if (picked == null) {
            if (resumeAfterPick) player.play()
            return@rememberLauncherForActivityResult
        }
        s.scope.launch {
            val name = withContext(Dispatchers.IO) { displayName(activity.contentResolver, picked) } ?: picked.lastPathSegment.orEmpty()
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            player.setMediaItem(exoItem(uri, picked to name), player.currentPosition)
            player.prepare()
            if (resumeAfterPick) player.play()
        }
    }

    fun setText(on: Boolean) {
        val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val b = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        // Embedded tracks without the default flag are not auto-selected: pick one explicitly.
        if (on && groups.none { it.isSelected }) groups.lastOrNull()?.let { b.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
        player.trackSelectionParameters = b.build()
    }

    fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        val vs = videoSize
        if (vs.width > 0 && vs.height > 0) {
            // The platform rejects ratios outside 1:2.39 .. 2.39:1.
            val r = (vs.width * vs.pixelWidthHeightRatio / vs.height).coerceIn(0.42f, 2.39f)
            b.setAspectRatio(Rational((r * 1000).roundToInt(), 1000))
        }
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(playing).setSeamlessResizeEnabled(false)
        return b.build()
    }

    if (!vault) {
        DisposableEffect(player) {
            val onPip = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
            // Android 11 has no auto-enter: go to PiP when the user leaves while playing.
            val onLeave = Runnable { if (Build.VERSION.SDK_INT < 31 && player.isPlaying) runCatching { activity.enterPictureInPictureMode(pipParams()) } }
            activity.addOnPictureInPictureModeChangedListener(onPip)
            activity.addOnUserLeaveHintListener(onLeave)
            onDispose {
                activity.removeOnPictureInPictureModeChangedListener(onPip)
                activity.removeOnUserLeaveHintListener(onLeave)
                if (Build.VERSION.SDK_INT >= 31) runCatching { activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) }
            }
        }
        LaunchedEffect(playing, videoSize) { runCatching { activity.setPictureInPictureParams(pipParams()) } }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    BackHandler { back() }
    ImmersiveBars(window, controls && !inPip)

    val view = LocalView.current
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(hdr) {
        window.colorMode = if (hdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        onDispose { window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT }
    }
    DisposableEffect(Unit) {
        val brightness = window.attributes.screenBrightness
        val orientation = activity.requestedOrientation
        onDispose {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
            activity.requestedOrientation = orientation
        }
    }
    DisposableEffect(player) {
        val keys: (KeyEvent) -> Boolean = { e ->
            val down = e.action == KeyEvent.ACTION_DOWN
            when (e.keyCode) {
                KeyEvent.KEYCODE_SPACE -> { if (down) togglePlay(player); true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) player.seekBack(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) player.seekForward(); true }
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DEL -> { if (down) back(); true }
                else -> false
            }
        }
        ViewerController.playerKeys = keys
        onDispose { if (ViewerController.playerKeys === keys) ViewerController.playerKeys = null }
    }

    LaunchedEffect(controls, playing, menu, scrub != null) {
        if (controls && playing && menu == null && scrub == null) {
            delay(3000)
            controls = false
        }
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(800)
            hint = null
        }
    }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        ContentFrame(player = player, modifier = Modifier.fillMaxSize())
        if (cues.isNotEmpty()) {
            Text(
                cues,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 24.dp, end = 24.dp, bottom = if (controls && !inPip) 132.dp else if (inPip) 4.dp else 32.dp)
                    .background(Color.Black.copy(alpha = .5f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White,
                fontSize = if (inPip) 10.sp else 18.sp,
                textAlign = TextAlign.Center,
            )
        }
        if (inPip) return@Box

        val audio = remember { activity.getSystemService(AudioManager::class.java) }
        val maxVolume = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(player) {
                    detectTapGestures(
                        onTap = { controls = !controls },
                        onDoubleTap = { p ->
                            if (p.x < size.width / 2) {
                                player.seekBack()
                                hint = "−10 detik"
                            } else {
                                player.seekForward()
                                hint = "+10 detik"
                            }
                        },
                        onLongPress = {
                            if (player.isPlaying) {
                                holding = true
                                player.setPlaybackSpeed(2f)
                            }
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (holding) {
                                holding = false
                                player.setPlaybackSpeed(speed)
                            }
                        },
                    )
                }
                .pointerInput(player) {
                    var volume = false
                    var level = 0f
                    detectVerticalDragGestures(
                        onDragStart = { p ->
                            volume = p.x > size.width / 2
                            level = if (volume) audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume.toFloat() else brightnessOf(activity)
                        },
                    ) { change, dy ->
                        change.consume()
                        level = (level - dy / (size.height * 0.6f)).coerceIn(0f, 1f)
                        val pct = (level * 100).roundToInt()
                        if (volume) {
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * maxVolume).roundToInt(), 0)
                            hint = "Volume $pct%"
                        } else {
                            window.attributes = window.attributes.apply { screenBrightness = level.coerceAtLeast(0.01f) }
                            hint = "Kecerahan $pct%"
                        }
                    }
                },
        )

        val pill = if (holding) "Ditahan: 2× kecepatan" else hint
        if (pill != null) {
            Text(
                pill,
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp)
                    .background(Color.Black.copy(alpha = .6f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (!controls) return@Box

        Row(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .55f), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali", tint = Color.White) }
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOf(subtitle, formatLabel).filter { it.isNotBlank() }.joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!vault) {
                IconButton(onClick = { runCatching { activity.enterPictureInPictureMode(pipParams()) } }) {
                    Icon(Icons.Filled.PictureInPictureAlt, "Picture-in-picture", tint = Color.White)
                }
            }
        }

        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.Filled.Replay10, "Mundur 10 detik", 56.dp) { player.seekBack() }
            RoundButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Jeda" else "Putar", 72.dp) { togglePlay(player) }
            RoundButton(Icons.Filled.Forward10, "Maju 10 detik", 56.dp) { player.seekForward() }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .7f))))
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            Slider(
                value = scrub ?: fraction,
                onValueChange = { scrub = it },
                onValueChangeFinished = {
                    scrub?.let { player.seekTo((it * duration).toLong()) }
                    scrub = null
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = .3f),
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = scrub?.let { (it * duration).toLong() } ?: position
                Text("${Fmt.duration(shown)} / ${Fmt.duration(duration)}", Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall)
                Box {
                    SmallButton(Icons.Filled.Speed, "Kecepatan") { menu = "speed" }
                    DropdownMenu(expanded = menu == "speed", onDismissRequest = { menu = null }) {
                        SPEEDS.forEach { v ->
                            DropdownMenuItem(
                                text = { Text(speedLabel(v)) },
                                onClick = {
                                    speed = v
                                    player.setPlaybackSpeed(v)
                                    menu = null
                                },
                                trailingIcon = { if (v == speed) Icon(Icons.Filled.Check, null) },
                            )
                        }
                    }
                }
                Box {
                    SmallButton(Icons.Filled.Subtitles, "Subtitle") { menu = "sub" }
                    DropdownMenu(expanded = menu == "sub", onDismissRequest = { menu = null }) {
                        if (hasText) {
                            DropdownMenuItem(
                                text = { Text("Tampilkan subtitle") },
                                onClick = {
                                    setText(!textOn)
                                    menu = null
                                },
                                trailingIcon = { if (textOn) Icon(Icons.Filled.Check, null) },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Muat subtitle…") },
                            onClick = {
                                menu = null
                                resumeAfterPick = player.isPlaying
                                if (vault) s.vault.hold()
                                runCatching {
                                    pickSubtitle.launch(arrayOf("application/x-subrip", "text/*", "application/octet-stream"))
                                }.onFailure {
                                    if (vault) s.vault.release()
                                    s.snack("Tidak ada pemilih file")
                                }
                            },
                        )
                    }
                }
                val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                SmallButton(Icons.Filled.ScreenRotation, "Putar layar") {
                    activity.requestedOrientation =
                        if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
            }
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(size).background(Color.Black.copy(alpha = .4f), CircleShape)) {
        Icon(icon, label, Modifier.size(32.dp), tint = Color.White)
    }
}

@Composable
private fun SmallButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, Modifier.size(20.dp), tint = Color.White)
    }
}

private fun togglePlay(p: Player) {
    if (p.isPlaying) {
        p.pause()
    } else {
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        p.play()
    }
}

/** "0,5×", "Normal", "1,25×" */
private fun speedLabel(v: Float) = if (v == 1f) "Normal" else v.toString().replace('.', ',').removeSuffix(",0") + "×"

private fun brightnessOf(activity: Activity): Float {
    val b = activity.window.attributes.screenBrightness
    if (b >= 0) return b
    return Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
}

/** [sub] = subtitle uri + file name (the extension picks the parser). */
private fun exoItem(uri: Uri, sub: Pair<Uri, String>?): ExoMediaItem {
    val b = ExoMediaItem.Builder().setUri(uri)
    if (sub != null) {
        val mime = when (sub.second.substringAfterLast('.', "").lowercase()) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        b.setSubtitleConfigurations(
            listOf(ExoMediaItem.SubtitleConfiguration.Builder(sub.first).setMimeType(mime).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()),
        )
    }
    return b.build()
}

/** "<video name>.srt" / ".vtt" next to a MediaStore video (MediaStore lists subtitle files to apps with video access). */
private fun sidecarSubtitle(cr: ContentResolver, video: Uri): Pair<Uri, String>? = runCatching {
    if (video.authority != MediaStore.AUTHORITY) return null
    val (name, path) = cr.query(
        video, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null,
    )?.use { c -> if (c.moveToFirst()) (c.getString(0) ?: return null) to (c.getString(1) ?: return null) else null } ?: return null
    val base = name.substringBeforeLast('.')
    val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    cr.query(
        files,
        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
        "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME} IN (?,?)",
        arrayOf(path, "$base.srt", "$base.vtt"),
        null,
    )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(files, c.getLong(0)) to (c.getString(1) ?: "$base.srt") else null }
}.getOrNull()

private fun displayName(cr: ContentResolver, uri: Uri): String? = runCatching {
    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()
