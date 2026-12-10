package app.rutea.android.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object Fmt {
    val es: Locale = Locale.forLanguageTag("es-ES")
    private val timeF = DateTimeFormatter.ofPattern("HH:mm", es)
    private val dayF = DateTimeFormatter.ofPattern("d 'de' MMMM", es)
    private val todayF = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", es)

    /** "850 m" · "12,4 km" */
    fun distance(meters: Double?): String {
        if (meters == null) return "—"
        if (meters < 1000) return "${meters.roundToInt()} m"
        val km = meters / 1000
        return String.format(es, if (km < 100) "%.1f" else "%.0f", km) + " km"
    }

    /** For distances that change while driving: "340 m", never "337 m". */
    fun roughDistance(meters: Double): String = distance(if (meters < 1000) (meters / 10).roundToInt() * 10.0 else meters)

    /** "16 min" · "2 h 10" */
    fun duration(seconds: Double?): String {
        if (seconds == null) return "—"
        val mins = (seconds / 60).roundToInt()
        if (mins < 60) return "$mins min"
        return "${mins / 60} h ${"%02d".format(mins % 60)}"
    }

    fun time(iso: String?): String = parse(iso)?.atZone(ZoneId.systemDefault())?.format(timeF) ?: "—"

    fun day(iso: String?): String = parse(iso)?.atZone(ZoneId.systemDefault())?.format(dayF) ?: ""

    fun today(): String = LocalDate.now().format(todayF).replaceFirstChar { it.uppercase(es) }

    fun parse(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun number1(v: Double): String = String.format(es, "%.1f", v)
}

/** Google encoded polyline (precision 5), as returned in RoutePlanDto.geometry. */
object Polyline {
    fun decode(encoded: String, precision: Double = 1e5): List<LatLng> {
        val out = mutableListOf<LatLng>()
        var index = 0
        var lat = 0
        var lng = 0
        fun next(): Int? {
            var result = 0
            var shift = 0
            while (index < encoded.length) {
                val b = encoded[index++].code - 63
                result = result or ((b and 0x1F) shl shift)
                shift += 5
                if (b < 0x20) return if (result and 1 != 0) (result shr 1).inv() else result shr 1
            }
            return null
        }
        while (index < encoded.length) {
            val dLat = next() ?: break
            val dLng = next() ?: break
            lat += dLat
            lng += dLng
            out += LatLng(lat / precision, lng / precision)
        }
        return out
    }
}

fun String.nilIfEmpty(): String? = trim().ifEmpty { null }
