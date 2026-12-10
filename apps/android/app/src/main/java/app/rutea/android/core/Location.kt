package app.rutea.android.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One-shot and continuous location, used for "start here", recalculation and the GPS map. */
class LocationService(private val context: Context) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _last = MutableStateFlow<Location?>(null)
    val last: StateFlow<Location?> = _last
    private val listeners = linkedSetOf<(Location) -> Unit>()
    private val listener = LocationListener { l -> _last.value = l; listeners.toList().forEach { it(l) } }

    val granted: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Exact position: without it neither arrivals nor directions make sense. */
    val fine: Boolean get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private val provider: String?
        get() = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { manager.isProviderEnabled(it) }

    @SuppressLint("MissingPermission")
    suspend fun current(): LatLng? {
        if (!granted) return null
        _last.value?.takeIf { System.currentTimeMillis() - it.time < 30_000 }?.let { return LatLng(it.latitude, it.longitude) }
        val p = provider ?: return null
        val loc = withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine<Location?> { c ->
                if (Build.VERSION.SDK_INT >= 30) {
                    manager.getCurrentLocation(p, null, ContextCompat.getMainExecutor(context)) { if (c.isActive) c.resume(it) }
                } else {
                    @Suppress("DEPRECATION")
                    manager.requestSingleUpdate(p, { if (c.isActive) c.resume(it) }, Looper.getMainLooper())
                }
            }
        } ?: manager.getLastKnownLocation(p)
        loc?.let { _last.value = it }
        return loc?.let { LatLng(it.latitude, it.longitude) }
    }

    /** Positions while somebody listens: the GPS screen, the arrival service or a door being marked. */
    @SuppressLint("MissingPermission")
    fun addListener(l: (Location) -> Unit) {
        listeners += l
        val p = provider ?: return
        // Asked again every time: the permission or the GPS may have been turned on since.
        if (granted) runCatching { manager.requestLocationUpdates(p, 1_000L, 0f, listener, Looper.getMainLooper()) }
    }

    fun removeListener(l: (Location) -> Unit) {
        listeners -= l
        if (listeners.isEmpty()) manager.removeUpdates(listener)
    }

    /** A fix good enough to mark a door; the best one after a few seconds otherwise. */
    suspend fun precise(): Location? {
        if (!fine) return null
        val from = System.currentTimeMillis()
        val keep: (Location) -> Unit = {}
        addListener(keep)
        try {
            var best: Location? = null
            for (i in 0 until 20) {
                delay(400)
                val l = _last.value
                if (l != null && l.time > from - 5_000 && l.accuracy <= (best?.accuracy ?: Float.MAX_VALUE)) best = l
                if (best != null && best.accuracy <= 15) break
            }
            return best?.takeIf { it.accuracy <= 50 }
        } finally {
            removeListener(keep)
        }
    }
}
