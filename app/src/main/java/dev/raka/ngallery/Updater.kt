package dev.raka.ngallery

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/**
 * In-app updater backed by GitHub Releases (`rakarmadi/ngallery`).
 * Verifies HTTPS transport, SHA-256 digest (from GitHub asset metadata or `.sha256` sidecar),
 * package name, and signing certificate match before handing the APK to the system installer.
 */
object Updater {
    private const val RELEASES_URL = "https://api.github.com/repos/rakarmadi/ngallery/releases?per_page=10"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val MAX_REDIRECTS = 5
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val SAFE_NAME = Regex("^[A-Za-z0-9._-]+$")

    data class Release(
        val version: String,
        val name: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSize: Long,
        val expectedSha256: String?,
        val sha256Url: String?,
    )

    sealed interface InstallResult {
        data object Launched : InstallResult
        data object NeedsPermission : InstallResult
        data class Error(val message: String) : InstallResult
    }

    fun clearOldUpdates(cacheDir: File) {
        val cutoff = System.currentTimeMillis() - 86_400_000L
        File(cacheDir, "updates").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    /** Returns the newest release ahead of [currentVersion], or null when already up to date. */
    suspend fun check(currentVersion: String): Release? = withContext(Dispatchers.IO) {
        val conn = openHttps(
            RELEASES_URL,
            headers = mapOf(
                "Accept" to "application/vnd.github+json",
                "User-Agent" to "nGallery/$currentVersion",
            ),
        )
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException(
                    when (code) {
                        403, 429 -> "Batas permintaan GitHub tercapai; coba lagi nanti"
                        404 -> "Rilis tidak ditemukan di GitHub"
                        else -> "Gagal memeriksa pembaruan (HTTP $code)"
                    },
                )
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseLatestRelease(body, currentVersion)
        } finally {
            conn.disconnect()
        }
    }

    /** Downloads [release] into app-private cache, verifies digest + signature, and returns the APK file. */
    suspend fun downloadAndVerify(
        ctx: Context,
        release: Release,
        onProgress: (done: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        if (!isTrustedGitHubHttpsUrl(release.apkUrl)) throw IOException("URL unduhan tidak dipercaya")
        val corCtx = currentCoroutineContext()
        val expectedSha = when {
            release.expectedSha256 != null -> release.expectedSha256
            release.sha256Url != null -> fetchSha256(release.sha256Url, release.version)
                ?: throw IOException("Gagal memverifikasi checksum APK dari server")
            else -> null
        }
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, safeApkName(release.apkName, release.version))
        val part = File(dir, "${target.name}.part")

        var conn: HttpURLConnection? = null
        val cancelHook = corCtx[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { conn?.disconnect() }
        }
        try {
            conn = openHttps(release.apkUrl, headers = mapOf("User-Agent" to "nGallery/${release.version}"))
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Unduhan gagal (HTTP $code)")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 16)
            var done = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    while (true) {
                        corCtx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        done += n
                        if (done - lastReport >= 131_072L || (total > 0 && done >= total)) {
                            lastReport = done
                            withContext(Dispatchers.Main) { onProgress(done, total) }
                        }
                    }
                }
            }
            if (done != lastReport) withContext(Dispatchers.Main) { onProgress(done, total) }
            val actualSha = md.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha != null && !actualSha.equals(expectedSha, ignoreCase = true)) {
                throw IOException("Checksum APK tidak cocok")
            }
            verifyApkMatchesInstalled(ctx, part)
            if (!part.renameTo(target)) throw IOException("Gagal menyiapkan file pembaruan")
            target
        } catch (t: Throwable) {
            part.delete()
            if (t is CancellationException) throw t
            if (t is IOException) throw t
            throw IOException(t.message ?: "Unduhan pembaruan gagal", t)
        } finally {
            cancelHook?.dispose()
            conn?.disconnect()
        }
    }

    /** Launches the Android package installer for [apk], or opens Unknown App Sources settings if needed. */
    fun installApk(activity: Activity, apk: File): InstallResult {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            runCatching {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")),
                )
            }
            return InstallResult.NeedsPermission
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", apk)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(intent)
            InstallResult.Launched
        }.getOrElse {
            InstallResult.Error(it.message ?: "Gagal membuka pemasang aplikasi")
        }
    }

    private fun openHttps(initialUrl: String, headers: Map<String, String>): HttpURLConnection {
        var current = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!isTrustedGitHubHttpsUrl(current)) {
                throw IOException("Menolak pengalihan ke host tidak dipercaya")
            }
            val url = URL(current)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IOException("Pengalihan tidak valid (HTTP $code)")
                current = URI(current).resolve(loc).toString()
                continue
            }
            return conn
        }
        throw IOException("Terlalu banyak pengalihan")
    }

    private fun fetchSha256(url: String, version: String): String? = runCatching {
        if (!isTrustedGitHubHttpsUrl(url)) return null
        val conn = openHttps(url, headers = mapOf("User-Agent" to "nGallery/$version"))
        try {
            if (conn.responseCode !in 200..299) return null
            parseSha256Sidecar(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun verifyApkMatchesInstalled(ctx: Context, apk: File) {
        val pm = ctx.packageManager
        val pkg = archiveInfo(pm, apk.path) ?: throw IOException("File yang diunduh bukan APK yang valid")
        if (pkg.packageName != ctx.packageName) {
            throw IOException("Nama paket tidak cocok (${pkg.packageName})")
        }
        val installed = installedInfo(pm, ctx.packageName)
        if (pkg.longVersionCode <= installed.longVersionCode) {
            throw IOException("Versi APK tidak lebih baru dari aplikasi yang terpasang")
        }
        val downloadedSigners = pkg.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (downloadedSigners.isEmpty() || downloadedSigners != installedSigners) {
            throw IOException("Tanda tangan APK tidak cocok dengan nGallery yang terpasang")
        }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else {
            pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        }

    @Suppress("DEPRECATION")
    private fun installedInfo(pm: PackageManager, packageName: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }

    internal fun safeApkName(name: String, version: String): String {
        val trimmed = name.trim()
        val fallback = "ngallery-${version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." || trimmed.contains('/') || trimmed.contains('\\')) return fallback
        if (!SAFE_NAME.matches(trimmed) || !trimmed.endsWith(".apk", ignoreCase = true)) return fallback
        return trimmed
    }

    internal fun isTrustedGitHubHttpsUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com")
    }

    internal fun parseSha256Sidecar(text: String): String? =
        text.trim().split(Regex("\\s+")).firstOrNull()?.takeIf { HEX64.matches(it) }?.lowercase()

    @Suppress("UNCHECKED_CAST")
    internal fun parseLatestRelease(json: String, currentVersion: String): Release? {
        val arr = Json.parse(json) as? List<*> ?: return null
        var best: Release? = null
        for (item in arr) {
            val o = item as? Map<String, Any?> ?: continue
            if (o["draft"] == true) continue
            val tag = (o["tag_name"] as? String)?.trim().orEmpty()
            if (tag.isEmpty()) continue
            val version = tag.removePrefix("v").removePrefix("V")
            if (compareVersions(version, currentVersion) <= 0) continue

            val assets = o["assets"] as? List<*> ?: continue
            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            var digest: String? = null
            var shaUrl: String? = null
            for (assetItem in assets) {
                val a = assetItem as? Map<String, Any?> ?: continue
                val name = (a["name"] as? String)?.trim().orEmpty()
                val url = (a["browser_download_url"] as? String)?.trim().orEmpty()
                if (!isTrustedGitHubHttpsUrl(url)) continue
                if (name.endsWith(".apk", ignoreCase = true) && apkUrl == null) {
                    apkUrl = url
                    apkName = safeApkName(name, version)
                    apkSize = (a["size"] as? Number)?.toLong() ?: 0L
                    val rawDigest = (a["digest"] as? String)?.trim().orEmpty()
                    if (rawDigest.startsWith("sha256:", ignoreCase = true)) {
                        digest = rawDigest.substringAfter(':').takeIf { HEX64.matches(it) }?.lowercase()
                    }
                } else if (name.endsWith(".apk.sha256", ignoreCase = true) && shaUrl == null) {
                    shaUrl = url
                }
            }
            if (apkUrl == null || apkName == null) continue
            val candidate = Release(
                version = version,
                name = (o["name"] as? String)?.trim().orEmpty().ifEmpty { "nGallery $version" },
                notes = (o["body"] as? String)?.trim().orEmpty(),
                apkUrl = apkUrl,
                apkName = apkName,
                apkSize = apkSize,
                expectedSha256 = digest,
                sha256Url = shaUrl,
            )
            if (best == null || compareVersions(candidate.version, best.version) > 0) best = candidate
        }
        return best
    }

    /** Minimal pure-Kotlin JSON parser so release parsing works identically in JVM unit tests and on Android. */
    private object Json {
        fun parse(s: String): Any? {
            var i = 0
            fun ws() { while (i < s.length && s[i] <= ' ') i++ }
            fun str(): String {
                i++ // opening "
                val sb = StringBuilder()
                while (i < s.length) {
                    val c = s[i++]
                    if (c == '"') return sb.toString()
                    if (c == '\\' && i < s.length) {
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> if (i + 4 <= s.length) {
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(e)
                        }
                    } else {
                        sb.append(c)
                    }
                }
                throw IOException("Unterminated JSON string")
            }
            fun value(): Any? {
                ws()
                if (i >= s.length) throw IOException("Unexpected end of JSON")
                return when (s[i]) {
                    '"' -> str()
                    '[' -> {
                        i++
                        val list = ArrayList<Any?>()
                        ws()
                        if (i < s.length && s[i] == ']') { i++; return list }
                        while (true) {
                            list += value()
                            ws()
                            if (i < s.length && s[i] == ',') { i++; continue }
                            if (i < s.length && s[i] == ']') { i++; return list }
                            throw IOException("Expected ',' or ']' in JSON array")
                        }
                    }
                    '{' -> {
                        i++
                        val map = LinkedHashMap<String, Any?>()
                        ws()
                        if (i < s.length && s[i] == '}') { i++; return map }
                        while (true) {
                            ws()
                            val k = str()
                            ws()
                            if (i >= s.length || s[i++] != ':') throw IOException("Expected ':' in JSON object")
                            map[k] = value()
                            ws()
                            if (i < s.length && s[i] == ',') { i++; continue }
                            if (i < s.length && s[i] == '}') { i++; return map }
                            throw IOException("Expected ',' or '}' in JSON object")
                        }
                    }
                    't' -> { i += 4; true }
                    'f' -> { i += 5; false }
                    'n' -> { i += 4; null }
                    else -> {
                        val start = i
                        while (i < s.length && s[i] in "-0123456789.eE+") i++
                        val num = s.substring(start, i)
                        num.toLongOrNull() ?: num.toDoubleOrNull() ?: throw IOException("Invalid JSON number: $num")
                    }
                }
            }
            return value()
        }
    }

    /** SemVer-aware comparison supporting optional `v` prefix and `-beta`/`-rc.1` pre-release suffixes. */
    internal fun compareVersions(a: String, b: String): Int {
        fun split(v: String): Pair<List<Int>, String?> {
            val clean = v.trim().removePrefix("v").removePrefix("V")
            val dash = clean.indexOf('-')
            val coreStr = if (dash < 0) clean else clean.substring(0, dash)
            val pre = if (dash < 0) null else clean.substring(dash + 1).takeIf { it.isNotEmpty() }
            val core = coreStr.split('.').map { it.toIntOrNull() ?: 0 }
            return core to pre
        }
        val (ca, pa) = split(a)
        val (cb, pb) = split(b)
        val len = maxOf(ca.size, cb.size)
        for (i in 0 until len) {
            val d = ca.getOrElse(i) { 0 }.compareTo(cb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        if (pa == pb) return 0
        if (pa == null) return 1
        if (pb == null) return -1
        val ta = pa.split('.')
        val tb = pb.split('.')
        val plen = maxOf(ta.size, tb.size)
        for (i in 0 until plen) {
            val sa = ta.getOrNull(i) ?: return -1
            val sb = tb.getOrNull(i) ?: return 1
            val na = sa.toIntOrNull()
            val nb = sb.toIntOrNull()
            val d = if (na != null && nb != null) na.compareTo(nb) else sa.compareTo(sb, ignoreCase = true)
            if (d != 0) return d
        }
        return 0
    }
}
