package dev.raka.ngallery.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.raka.ngallery.MainActivity

/** Screen 0: shown while there is no media access. */
@Composable
fun Onboarding(activity: MainActivity) {
    // Once denied twice the system stops showing the dialog; after the first request, offer app settings too.
    var asked by rememberSaveable { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxHeight().padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 20.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Icon(Icons.Filled.PhotoAlbum, null, Modifier.size(36.dp), tint = cs.primary)
                    Text("Selamat datang di nGallery", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Satu izin wajib. Izin opsional bisa diaktifkan nanti dari Pengaturan.",
                        Modifier.padding(top = 10.dp, bottom = 20.dp),
                        color = cs.onSurfaceVariant,
                    )
                    Perm(
                        Icons.Filled.Image, "Wajib", "Foto dan video",
                        "Pilih \"Izinkan semua\" agar seluruh foto dan video tampil. " +
                            "Jika pilih sebagian, nGallery hanya menampilkan item yang dipilih.",
                        required = true,
                    )
                    if (Build.VERSION.SDK_INT >= 31) {
                        Perm(
                            Icons.Filled.Edit, "Opsional", "Kelola media",
                            "Hapus, pindah ke sampah, dan favorit langsung berjalan tanpa dialog konfirmasi sistem setiap kali.",
                        ) {
                            if (activity.canManageMedia) Icon(Icons.Filled.CheckCircle, "Aktif", tint = cs.primary)
                            else TextButton(onClick = { activity.requestManageMedia() }) { Text("Aktifkan") }
                        }
                    }
                }
                Button(
                    onClick = {
                        asked = true
                        activity.requestMedia()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Izinkan akses foto") }
                if (asked) {
                    TextButton(onClick = { openAppSettings(activity) }, Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Izin ditolak? Buka pengaturan aplikasi")
                    }
                }
            }
        }
    }
}

private fun openAppSettings(activity: MainActivity) {
    runCatching {
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }
}

@Composable
private fun Perm(icon: ImageVector, tag: String, title: String, text: String, required: Boolean = false, trailing: @Composable () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, Modifier.padding(top = 2.dp).size(24.dp), tint = cs.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(tag, style = MaterialTheme.typography.labelMedium, color = if (required) cs.primary else cs.onSurfaceVariant)
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        trailing()
    }
}
