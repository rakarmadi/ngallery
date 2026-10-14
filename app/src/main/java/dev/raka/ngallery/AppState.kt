package dev.raka.ngallery

import android.app.PendingIntent
import android.view.KeyEvent
import androidx.activity.result.IntentSenderRequest
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.raka.ngallery.media.Album
import dev.raka.ngallery.media.Filter
import dev.raka.ngallery.media.MediaItem
import dev.raka.ngallery.media.MediaRepo
import dev.raka.ngallery.ui.browseKey
import dev.raka.ngallery.ui.viewerKey
import dev.raka.ngallery.vault.Vault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

enum class Tab { Photos, Albums, Search }

/** Pushed over the current tab. Back pops. */
sealed interface Screen {
    data class AlbumView(val album: Album) : Screen
    data class Filtered(val filter: Filter) : Screen // Favorites, Videos, Trash
    data object Vault : Screen
}

/** [items] is the list the viewer swipes through; [index] the one tapped. */
data class ViewerRequest(val items: List<MediaItem>, val index: Int)

class AppState(val activity: MainActivity) {
    val repo = MediaRepo(activity)
    val prefs = Prefs(activity)
    val vault = Vault(activity)
    val scope get() = activity.lifecycleScope
    val snackbar = SnackbarHostState()

    var tab by mutableStateOf(Tab.Photos)
    val stack = mutableStateListOf<Screen>()
    var viewer by mutableStateOf<ViewerRequest?>(null)
    /** ≥ 840dp: DeX, Fold, tablet, landscape. Set by the layout. */
    var wide by mutableStateOf(false)

    /** Every image + video (Filter.All), newest first. Refreshed on each MediaStore change. */
    var all by mutableStateOf<List<MediaItem>>(emptyList())
    var loaded by mutableStateOf(false)

    /** Multi-select in the visible grid, by MediaItem.id. Empty = not selecting. */
    val selection = mutableStateMapOf<Long, MediaItem>()

    /** Non-null shows the "move to locked folder" dialog (owned by vault UI). */
    var moveToVault by mutableStateOf<List<MediaItem>?>(null)

    init {
        scope.launch {
            repo.version.collectLatest {
                all = repo.query(Filter.All)
                loaded = true
            }
        }
    }

    val top: Screen? get() = stack.lastOrNull()

    fun push(screen: Screen) {
        selection.clear()
        stack += screen
    }

    fun open(items: List<MediaItem>, index: Int) {
        viewer = ViewerRequest(items, index)
    }

    fun snack(msg: String) {
        scope.launch { snackbar.showSnackbar(msg) }
    }

    /** True when something consumed the back press. */
    fun onBack(): Boolean {
        when {
            viewer != null -> viewer = null
            selection.isNotEmpty() -> selection.clear()
            stack.isNotEmpty() -> stack.removeAt(stack.lastIndex)
            tab != Tab.Photos -> tab = Tab.Photos
            else -> return false
        }
        return true
    }

    val canGoBack get() = viewer != null || selection.isNotEmpty() || stack.isNotEmpty() || tab != Tab.Photos

    /** Hardware keyboard (DeX). Vault screens take their own input (PIN typing) through Compose focus. */
    fun onKey(e: KeyEvent): Boolean = when {
        viewer != null -> viewerKey(this, e)
        top == Screen.Vault -> false
        else -> browseKey(this, e)
    }

    private var pending: CompletableDeferred<Boolean>? = null

    /** Launches a MediaStore create*Request. True if the user (or MANAGE_MEDIA) approved. */
    suspend fun request(pi: PendingIntent): Boolean {
        val d = CompletableDeferred<Boolean>()
        pending?.complete(false)
        pending = d
        activity.intentSender.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        return d.await()
    }

    internal fun onRequestResult(ok: Boolean) {
        pending?.complete(ok)
        pending = null
    }
}
