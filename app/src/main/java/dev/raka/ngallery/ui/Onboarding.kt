package dev.raka.ngallery.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                    Box(
                        Modifier.size(72.dp).clip(RoundedCornerShape(22.dp)).background(cs.primary),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.PhotoAlbum, null, Modifier.size(40.dp), tint = cs.onPrimary) }
                    Text("Selamat datang di nGallery", Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Satu izin wajib. Izin opsional bisa diaktifkan nanti dari Pengaturan.",
                        Modifier.padding(top = 10.dp, bottom = 20.dp),
                        color = cs.onSurfaceVariant,
                    )
                    Perm(
                        Icons.Filled.Image, "Wajib", "Foto dan video",
                        "READ_MEDIA_IMAGES + READ_MEDIA_VIDEO. Pilih \"Izinkan semua\". " +
                            "Kalau pilih sebagian, nGallery hanya menampilkan item yang dipilih.",
                    )
                    if (Build.VERSION.SDK_INT >= 31) {
                        Perm(
                            Icons.Filled.Edit, "Opsional", "Kelola media",
                            "MANAGE_MEDIA. Hapus, pindah ke sampah, dan favorit langsung jalan tanpa dialog konfirmasi sistem setiap kali.",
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
private fun Perm(icon: ImageVector, tag: String, title: String, text: String, trailing: @Composable () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = cs.primary) }
        Column(Modifier.weight(1f)) {
            Text(tag.uppercase(), color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        trailing()
    }
}
