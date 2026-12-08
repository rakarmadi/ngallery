package dev.raka.ngallery.media

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

@Immutable
data class MediaItem(
    val id: Long,
    /** Images or Video collection URI: what loadThumbnail, ImageDecoder, ExoPlayer and the create*Request calls take. */
    val uri: Uri,
    val video: Boolean,
    val name: String,
    val mime: String,
    /** DATE_TAKEN, else DATE_MODIFIED. Epoch ms. */
    val taken: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val bucketId: Long,
    val bucket: String,
    /** RELATIVE_PATH, e.g. "DCIM/Camera/". */
    val path: String,
    val favorite: Boolean,
    /** Trash expiry (epoch ms); 0 when not trashed. */
    val expires: Long,
    val orientation: Int,
)

@Immutable
data class Album(val bucketId: Long, val name: String, val path: String, val count: Int, val size: Long, val cover: MediaItem)

enum class Filter { All, Videos, Favorites, Trash }

class MediaRepo(ctx: Context) {
    private val cr: ContentResolver = ctx.contentResolver
    private val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private val _version = MutableStateFlow(0)
    /** Bumped on any MediaStore change (debounced 300 ms). Screens re-query when it changes. */
    val version: StateFlow<Int> = _version

    /** Refresh after returning from Android's permission/settings screens. */
    fun refresh() { _version.value++ }

    private val main = Handler(Looper.getMainLooper())
    private val bump = Runnable { _version.value++ }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(bump)
            main.postDelayed(bump, 300)
        }
    }

    init {
        cr.registerContentObserver(files, true, observer)
    }

    fun close() {
        cr.unregisterContentObserver(observer)
        main.removeCallbacks(bump)
    }

    /** Images + videos, newest first. [bucketId] limits to one album. */
    suspend fun query(filter: Filter = Filter.All, bucketId: Long? = null): List<MediaItem> = withContext(Dispatchers.IO) {
        val sel = StringBuilder("${FileColumns.MEDIA_TYPE} IN (${FileColumns.MEDIA_TYPE_IMAGE},${FileColumns.MEDIA_TYPE_VIDEO})")
        val args = ArrayList<String>()
        if (filter == Filter.Videos) sel.append(" AND ${FileColumns.MEDIA_TYPE}=${FileColumns.MEDIA_TYPE_VIDEO}")
        if (filter == Filter.Favorites) sel.append(" AND ${MediaStore.MediaColumns.IS_FAVORITE}=1")
        if (bucketId != null) { sel.append(" AND ${MediaStore.MediaColumns.BUCKET_ID}=?"); args += bucketId.toString() }
        val q = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, sel.toString())
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args.toTypedArray())
            if (filter == Filter.Trash) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val out = ArrayList<MediaItem>()
        cr.query(files, PROJECTION, q, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(FileColumns._ID)
            val iType = c.getColumnIndexOrThrow(FileColumns.MEDIA_TYPE)
            val iName = c.getColumnIndexOrThrow(FileColumns.DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(FileColumns.MIME_TYPE)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val iMod = c.getColumnIndexOrThrow(FileColumns.DATE_MODIFIED)
            val iSize = c.getColumnIndexOrThrow(FileColumns.SIZE)
            val iW = c.getColumnIndexOrThrow(FileColumns.WIDTH)
            val iH = c.getColumnIndexOrThrow(FileColumns.HEIGHT)
            val iDur = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val iBid = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_ID)
            val iBn = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val iPath = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            val iFav = c.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_FAVORITE)
            val iExp = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
            val iOri = c.getColumnIndexOrThrow(MediaStore.MediaColumns.ORIENTATION)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val video = c.getInt(iType) == FileColumns.MEDIA_TYPE_VIDEO
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val taken = c.getLong(iTaken).takeIf { it > 0 } ?: (c.getLong(iMod) * 1000)
                out += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    video = video,
                    name = c.getString(iName) ?: "",
                    mime = c.getString(iMime) ?: "",
                    taken = taken,
                    size = c.getLong(iSize),
                    width = c.getInt(iW),
                    height = c.getInt(iH),
                    durationMs = c.getLong(iDur),
                    bucketId = c.getLong(iBid),
                    bucket = c.getString(iBn) ?: "",
                    path = c.getString(iPath) ?: "",
                    favorite = c.getInt(iFav) == 1,
                    expires = c.getLong(iExp) * 1000,
                    orientation = c.getInt(iOri),
                )
            }
        }
        // ponytail: sort in memory (DATE_TAKEN is null for some files, so SQL order is wrong); ~5 ms for 30k items.
        out.sortByDescending { it.taken }
        out
    }

    /** Albums from one full query, biggest first. [items] = query(Filter.All). */
    fun albums(items: List<MediaItem>): List<Album> =
        items.groupBy { it.bucketId }.map { (id, list) ->
            Album(id, list[0].bucket, list[0].path, list.size, list.sumOf { it.size }, list[0])
        }.sortedByDescending { it.count }

    // Requests: launch the PendingIntent with AppState.request(). With MANAGE_MEDIA the system approves without a dialog.
    fun trashRequest(uris: Collection<Uri>, trash: Boolean = true): PendingIntent = MediaStore.createTrashRequest(cr, uris, trash)
    fun favoriteRequest(uris: Collection<Uri>, favorite: Boolean): PendingIntent = MediaStore.createFavoriteRequest(cr, uris, favorite)
    fun deleteRequest(uris: Collection<Uri>): PendingIntent = MediaStore.createDeleteRequest(cr, uris)
    fun writeRequest(uris: Collection<Uri>): PendingIntent = MediaStore.createWriteRequest(cr, uris)

    /** Moves to [relativePath] (e.g. "Pictures/Trip/"). Needs a granted [writeRequest] first. Returns the number moved. */
    suspend fun move(uris: Collection<Uri>, relativePath: String): Int = withContext(Dispatchers.IO) {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath) }
        uris.count { runCatching { cr.update(it, v, null) > 0 }.getOrDefault(false) }
    }

    companion object {
        private val PROJECTION = arrayOf(
            FileColumns._ID, FileColumns.MEDIA_TYPE, FileColumns.DISPLAY_NAME, FileColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_TAKEN, FileColumns.DATE_MODIFIED, FileColumns.SIZE, FileColumns.WIDTH, FileColumns.HEIGHT,
            MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.ORIENTATION,
        )
    }
}
