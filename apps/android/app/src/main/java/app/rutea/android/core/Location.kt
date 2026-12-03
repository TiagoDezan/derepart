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
    private val listener = LocationListener { _last.value = it }

    val granted: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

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

    @SuppressLint("MissingPermission")
    fun startUpdating() {
        if (!granted) return
        val p = provider ?: return
        manager.requestLocationUpdates(p, 2_000L, 5f, listener, Looper.getMainLooper())
    }

    fun stopUpdating() = manager.removeUpdates(listener)
}
