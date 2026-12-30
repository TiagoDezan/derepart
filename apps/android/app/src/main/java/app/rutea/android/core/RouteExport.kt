package app.rutea.android.core

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Sends the next stops, in Rutea's order, to Google Maps. Only open stops are sent, so opening it again
 * after finishing a block sends the next one. Waze takes a single destination ("Navegar" covers it).
 */
object RouteExport {
    private const val MAPS = "com.google.android.apps.maps"

    fun hasGoogleMaps(context: Context) = runCatching { context.packageManager.getPackageInfo(MAPS, 0) }.isSuccess

    /** Google documents 9 waypoints + destination in its app and 3 + destination in a phone's browser. */
    fun block(r: RouteDto, hasApp: Boolean): List<LatLng> {
        val current = r.current
        return (listOfNotNull(current) + r.ordered.filter { it.status.isOpen && it.id != current?.id }).mapNotNull { it.position }.take(if (hasApp) 10 else 4)
    }

    fun travelMode(v: VehicleType?) = if (v == VehicleType.BICYCLE) "bicycling" else "driving"

    /** Without origin, the app starts where the driver is. */
    fun url(stops: List<LatLng>, vehicle: VehicleType? = null): String? {
        val last = stops.lastOrNull() ?: return null
        fun p(l: LatLng) = "${l.lat},${l.lng}"
        val middle = stops.dropLast(1).joinToString("%7C") { p(it) }
        return "https://www.google.com/maps/dir/?api=1&travelmode=${travelMode(vehicle)}&destination=${p(last)}" + if (middle.isEmpty()) "" else "&waypoints=$middle"
    }

    fun open(context: Context, r: RouteDto, vehicle: VehicleType?): Boolean {
        val app = hasGoogleMaps(context)
        val url = url(block(r, app), vehicle) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (app) intent.setPackage(MAPS)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
