package dev.raka.ngallery

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.raka.ngallery.media.Places
import dev.raka.ngallery.ui.clearOldPrivateShares
import dev.raka.ngallery.ui.App
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.raka.ngallery.ui.NGalleryTheme
import dev.raka.ngallery.ui.Onboarding

enum class Access { None, Partial, Full }

class MainActivity : ComponentActivity() {
    /** Full = all photos and videos. Partial = Android 14+ "Select photos": only the chosen items are visible. */
    var access by mutableStateOf(Access.None)
        private set
    /** MANAGE_MEDIA special access (Android 12+): write/trash/delete requests skip the system dialog. */
    var canManageMedia by mutableStateOf(false)
        private set
    var state: AppState? = null
        private set

    val intentSender = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        state?.onRequestResult(it.resultCode == RESULT_OK)
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshAccess()
        state?.repo?.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) {
            clearOldPrivateShares(cacheDir)
            Updater.clearOldUpdates(cacheDir)
            java.io.File(cacheDir, "share").deleteRecursively()
        }
        refreshAccess()
        setContent {
            NGalleryTheme {
                if (access == Access.None) {
                    Onboarding(this)
                } else {
                    App(state ?: AppState(this).also { state = it })
                }
            }
        }
    }

    /** Opens the system permission dialog. With Partial access this re-opens the photo picker ("Pilih foto lagi"). */
    fun requestMedia() {
        val p = mutableListOf(Manifest.permission.ACCESS_MEDIA_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) p += listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else p += Manifest.permission.READ_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT >= 34) p += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        permissions.launch(p.toTypedArray())
    }

    /** Android 12+ only (the setting does not exist on 11). */
    fun requestManageMedia() {
        startActivity(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:$packageName")))
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private var locationGranted: Boolean? = null

    private fun refreshAccess() {
        val location = granted(Manifest.permission.ACCESS_MEDIA_LOCATION)
        if (locationGranted != null && locationGranted != location) {
            Places.reset()
            state?.let { Places.ensureIndexing(applicationContext, it.all) }
        }
        locationGranted = location
        access = when {
            Build.VERSION.SDK_INT < 33 -> if (granted(Manifest.permission.READ_EXTERNAL_STORAGE)) Access.Full else Access.None
            granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> Access.Full
            Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
            else -> Access.None
        }
        canManageMedia = Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(this)
    }

    override fun onResume() {
        super.onResume()
        state?.vault?.onAppForeground()
        refreshAccess()
        state?.repo?.refresh()
    }

    // App to background or screen off: the locked folder locks (Vault decides about its own pickers/share sheets).
    override fun onStop() {
        super.onStop()
        state?.vault?.onAppBackground()
    }

    override fun onDestroy() {
        state?.close()
        super.onDestroy()
    }

    // Before Compose focus handling, so shortcuts work without a focused node. Dialogs have their own windows.
    // ComponentActivity marks this Android framework override as restricted; interception is needed before Compose focus handling.
    @Suppress("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        state?.onKey(event) == true || super.dispatchKeyEvent(event)
}
