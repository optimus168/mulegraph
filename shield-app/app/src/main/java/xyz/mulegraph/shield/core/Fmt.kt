package xyz.mulegraph.shield.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

object Fmt {
    /** Indian digit grouping without decimals: 145000.0 → "₹1,45,000". */
    fun inr(v: Double): String {
        val n = abs(v).roundToLong().toString()
        val grouped = if (n.length <= 3) n else {
            val head = n.dropLast(3)
            head.reversed().chunked(2).joinToString(",").reversed() + "," + n.takeLast(3)
        }
        return (if (v < 0) "-₹" else "₹") + grouped
    }

    var zone: ZoneId = ZoneId.systemDefault()
    private val TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    fun time(t: Long): String = TIME.format(Instant.ofEpochMilli(t).atZone(zone))
    fun clock(t: Long): String = CLOCK.format(Instant.ofEpochMilli(t).atZone(zone))

    fun gap(ms: Long): String {
        val min = (ms / 60_000).coerceAtLeast(0)
        return when {
            min < 1 -> "under a minute"
            min < 60 -> "$min min"
            min < 48 * 60 -> "${min / 60} h" + (if (min % 60 > 0) " ${min % 60} min" else "")
            else -> "${min / 1440} days"
        }
    }

    /** Masks long digit runs (account or phone numbers) to their last 4 digits, as banks do in SMS. */
    fun maskDigits(s: String): String = Regex("""\d{7,}""").replace(s) { "XX" + it.value.takeLast(4) }

    fun maskEmail(e: String): String {
        val at = e.indexOf('@')
        return if (at <= 1) e else e.first() + "***" + e.substring(at)
    }
}
