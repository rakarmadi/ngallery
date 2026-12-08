package dev.raka.ngallery

import android.content.Context
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

object Fmt {
    val ID: Locale = Locale.forLanguageTag("id")
    private val time = DateTimeFormatter.ofPattern("HH.mm", ID)
    private val weekday = DateTimeFormatter.ofPattern("EEEE, d MMM", ID)
    private val dayFull = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", ID)
    private val month = DateTimeFormatter.ofPattern("MMMM yyyy", ID)
    private val monthShort = DateTimeFormatter.ofPattern("MMM yyyy", ID)
    private val full = DateTimeFormatter.ofPattern("d MMM yyyy, HH.mm", ID)
    private val units = arrayOf("KB", "MB", "GB", "TB")

    private fun zoned(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    fun localDate(ms: Long): LocalDate = zoned(ms).toLocalDate()

    /** Decimal units with Indonesian decimal comma, like One UI: "4,2 MB". */
    fun size(b: Long): String {
        if (b < 1000) return "$b B"
        var v = b / 1000.0
        var i = 0
        while (v >= 1000 && i < units.lastIndex) { v /= 1000; i++ }
        return if (v >= 100) "${v.roundToLong()} ${units[i]}" else String.format(ID, "%.1f %s", v, units[i])
    }

    /** "12.408" */
    fun count(n: Number): String = NumberFormat.getIntegerInstance(ID).format(n)

    /** Timeline day header: "Hari ini", "Kemarin", "Sabtu, 11 Okt", "Sabtu, 11 Okt 2025". */
    fun day(d: LocalDate): String {
        val today = LocalDate.now()
        return when {
            d == today -> "Hari ini"
            d == today.minusDays(1) -> "Kemarin"
            d.year == today.year -> weekday.format(d)
            else -> dayFull.format(d)
        }
    }

    fun dayFull(ms: Long): String = dayFull.format(zoned(ms))
    fun month(ms: Long): String = month.format(zoned(ms)).replaceFirstChar { it.titlecase(ID) }
    fun monthShort(ms: Long): String = monthShort.format(zoned(ms))
    fun time(ms: Long): String = time.format(zoned(ms))
    fun dateTime(ms: Long): String = full.format(zoned(ms))

    /** "3:08", "1:02:45" */
    fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(ID, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(ID, "%d:%02d", s / 60, s % 60)
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ngallery", Context.MODE_PRIVATE)

    /** Timeline columns on phone: 3, 4, 6 or 10 (10 = month mode). */
    var columns: Int
        get() = sp.getInt("columns", 4)
        set(v) = sp.edit().putInt("columns", v).apply()

    /** Pinned album bucket ids, in display order. */
    var pinned: List<Long>
        get() = sp.getString("pinned", null)?.split(',')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
        set(v) = sp.edit().putString("pinned", v.joinToString(",")).apply()

    /** Timeline columns on wide layout (≥ 840dp). */
    var columnsWide: Int
        get() = sp.getInt("columnsWide", 8)
        set(v) = sp.edit().putInt("columnsWide", v).apply()

    /** "Kelola media" hint banner dismissed. */
    var manageHintDismissed: Boolean
        get() = sp.getBoolean("manageHintDismissed", false)
        set(v) = sp.edit().putBoolean("manageHintDismissed", v).apply()

    /** Epoch millis of the last completed GitHub Releases update check. */
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()
}
