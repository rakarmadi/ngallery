package dev.raka.ngallery.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import dev.raka.ngallery.AppState
import dev.raka.ngallery.media.MediaItem
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal fun clearOldPrivateShares(cacheDir: File) {
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    File(cacheDir, "private-share").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
}

internal fun canPrivateShare(items: List<MediaItem>): Boolean =
    items.isNotEmpty() && items.all {
        !it.video && it.mime.equals("image/jpeg", true) &&
            it.width > 0 && it.height > 0 && it.width.toLong() * it.height <= 24_000_000L
    }

/** Makes new JPEG pixels, not a metadata edit: GPS, other metadata, HDR and motion data are discarded. */
private fun makePrivateCopies(s: AppState, items: List<MediaItem>): List<File> {
    require(items.isNotEmpty() && items.all { !it.video && it.mime.equals("image/jpeg", true) }) { "Hanya foto JPEG yang didukung" }
    val dir = File(s.activity.cacheDir, "private-share").apply { mkdirs() }
    clearOldPrivateShares(s.activity.cacheDir)
    val files = mutableListOf<File>()
    try {
        items.forEach { item ->
            require(item.width > 0 && item.height > 0 && item.width.toLong() * item.height <= 24_000_000L) {
                "Foto terlalu besar atau ukurannya tidak diketahui (maksimum 24 MP)"
            }
            val file = File(dir, "${UUID.randomUUID()}.jpg")
            files.add(file)
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(s.activity.contentResolver, item.uri)) { decoder, info, _ ->
                require(info.size.width.toLong() * info.size.height <= 24_000_000L) { "Foto terlalu besar (maksimum 24 MP)" }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            try {
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            } finally { bitmap.recycle() }
        }
        return files
    } catch (e: Throwable) {
        files.forEach { it.delete() }
        throw e
    }
}

@Composable
internal fun ShareOptions(s: AppState, items: List<MediaItem>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bagikan foto") },
        text = { Text("Salinan tanpa metadata dibuat ulang sebagai JPEG. Kualitas dapat berubah; HDR dan Motion Photo tidak ikut. File asli tidak diubah.") },
        confirmButton = {
            TextButton(
                enabled = canPrivateShare(items),
                onClick = {
                onDismiss()
                s.scope.launch {
                    try {
                        val files = withContext(Dispatchers.IO) { makePrivateCopies(s, items) }
                        val uris = files.map { FileProvider.getUriForFile(s.activity, "${s.activity.packageName}.files", it) }
                        val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                        intent.type = "image/jpeg"
                        intent.clipData = ClipData.newUri(s.activity.contentResolver, "Foto", uris[0]).apply {
                            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                        }
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        s.activity.startActivity(Intent.createChooser(intent, "Bagikan tanpa metadata"))
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { s.snack("Gagal menyiapkan salinan: ${e.message ?: "kesalahan"}") }
                }
            }) { Text("Tanpa metadata") }
        },
        dismissButton = { TextButton(onClick = { onDismiss(); shareItems(s.activity, items) }) { Text("File asli") } },
    )
}
