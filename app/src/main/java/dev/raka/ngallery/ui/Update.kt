package dev.raka.ngallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.AppState
import dev.raka.ngallery.Fmt
import dev.raka.ngallery.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun UpdateDialog(s: AppState, release: Updater.Release, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var done by remember { mutableLongStateOf(0L) }
    var total by remember { mutableLongStateOf(release.apkSize) }
    var apk by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val downloading = downloadJob?.isActive == true

    fun triggerInstall(file: File) {
        error = null
        when (val res = Updater.installApk(s.activity, file)) {
            Updater.InstallResult.Launched -> info = "Terverifikasi dan siap dipasang."
            Updater.InstallResult.NeedsPermission -> info = "Izinkan pemasangan dari sumber ini di Pengaturan, lalu ketuk Pasang lagi."
            is Updater.InstallResult.Error -> error = res.message
        }
    }

    val cancelAndDismiss = {
        downloadJob?.cancel()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = cancelAndDismiss,
        title = { Text(release.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    buildString {
                        append("v${release.version}")
                        if (release.apkSize > 0) append(" · ${Fmt.size(release.apkSize)}")
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (release.notes.isNotEmpty()) {
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        Text(release.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (downloading) {
                    if (total > 0) {
                        LinearProgressIndicator({ (done.toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        Text(
                            if (done >= total) "Memverifikasi tanda tangan…" else "${Fmt.size(done)} / ${Fmt.size(total)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Mengunduh… ${Fmt.size(done)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (info != null) {
                    Text(info!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val ready = apk
            when {
                downloading -> {}
                ready != null -> Button(onClick = { triggerInstall(ready) }) { Text("Pasang") }
                else -> Button(onClick = {
                    error = null
                    info = null
                    done = 0L
                    total = release.apkSize
                    downloadJob = scope.launch {
                        try {
                            val file = Updater.downloadAndVerify(s.activity.applicationContext, release) { d, t ->
                                done = d
                                if (t > 0) total = t
                            }
                            apk = file
                            triggerInstall(file)
                        } catch (_: CancellationException) {
                            // User cancelled.
                        } catch (e: Exception) {
                            error = e.message ?: "Pembaruan gagal"
                        } finally {
                            downloadJob = null
                        }
                    }
                }) { Text("Unduh & pasang") }
            }
        },
        dismissButton = { TextButton(onClick = cancelAndDismiss) { Text(if (downloading) "Batal" else "Tutup") } },
    )
}
