package dev.raka.ngallery.media

import android.content.ContentResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest

internal fun sha256(input: InputStream, checkCancelled: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        checkCancelled()
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

data class DuplicateResult(val items: List<MediaItem>, val failed: Int)

/** Only hash same-size files; failures are omitted, never considered duplicates. */
suspend fun findDuplicates(resolver: ContentResolver, items: List<MediaItem>, progress: (Int, Int) -> Unit): DuplicateResult = withContext(Dispatchers.IO) {
    val candidates = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }.flatten()
    val groups = LinkedHashMap<Pair<Long, String>, MutableList<MediaItem>>()
    var failed = 0
    val job = currentCoroutineContext()
    candidates.forEachIndexed { i, item ->
        job.ensureActive()
        try {
            val hash = (resolver.openInputStream(item.uri) ?: error("Cannot open file")).use { sha256(it) { job.ensureActive() } }
            groups.getOrPut(item.size to hash) { mutableListOf() }.add(item)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failed++
        }
        progress(i + 1, candidates.size)
    }
    DuplicateResult(groups.values.filter { it.size > 1 }.flatten(), failed)
}
