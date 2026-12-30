package app.rutea.android.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.rutea.android.MainActivity
import app.rutea.android.R
import kotlinx.coroutines.launch
import java.io.File

/** Where a tap outside the app leads. */
enum class AppLink { ROUTE, NAVIGATE, SCAN, FAILED }

/**
 * The route outside the app: home screen widget, ongoing notification (also on the lock screen) and the
 * question on arrival. The lock screen is public: the address is shown, never the recipient's name.
 */
object RoutePresence {
    const val ONGOING = 1
    const val ARRIVAL = 2
    private const val CHANNEL_ROUTE = "route"
    private const val CHANNEL_ARRIVAL = "arrival"

    fun update(context: Context, model: AppModel) {
        val r = model.route
        RouteWidget.refresh(context, r)
        val nm = context.getSystemService(NotificationManager::class.java)
        val d = r?.takeIf { it.status == RouteStatus.IN_PROGRESS }?.current
        fun closed(id: String) = r?.deliveries?.firstOrNull { it.id == id }?.status?.isOpen != true
        RouteService.arrived?.let { if (closed(it)) { nm.cancel(ARRIVAL); RouteService.arrived = null } }
        RouteService.announced?.let { if (closed(it)) RouteService.announced = null }  // a stop put back to pending can be announced again
        if (r == null || d == null) {
            RouteService.stop(context)
            nm.cancel(ONGOING)
            return
        }
        if ((model.arrivalAlerts || model.guidance.active || model.isSharing) && model.location.fine) RouteService.start(context) else RouteService.stop(context)
        if (canNotify(context)) nm.notify(ONGOING, ongoing(context, r, d))
    }

    fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_ROUTE, "Ruta en curso", NotificationManager.IMPORTANCE_LOW).apply { description = "La siguiente parada, mientras repartes" },
                NotificationChannel(CHANNEL_ARRIVAL, "Llegada a la parada", NotificationManager.IMPORTANCE_HIGH).apply { description = "Para marcar la entrega al llegar" },
            ),
        )
    }

    fun open(context: Context, link: AppLink, stop: String? = null): PendingIntent = PendingIntent.getActivity(
        context, link.ordinal,
        Intent(context, MainActivity::class.java).setAction("app.rutea.android.$link").putExtra("link", link.name).putExtra("stop", stop)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** "Entregado" without opening the app. */
    private fun deliver(context: Context, stop: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, DeliveredReceiver::class.java).putExtra("stop", stop),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun ongoing(context: Context, r: RouteDto, d: DeliveryDto): android.app.Notification {
        channels(context)
        val total = r.deliveries.size
        val done = r.deliveries.count { !it.status.isOpen }
        val index = r.ordered.indexOfFirst { it.id == d.id } + 1
        val b = NotificationCompat.Builder(context, CHANNEL_ROUTE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF0B7A55.toInt())
            .setContentTitle(d.streetLine)
            .setContentText(listOfNotNull("Parada $index de $total", d.city, d.etaAt?.let { "≈ ${Fmt.time(it)}" }).joinToString(" · "))
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open(context, AppLink.ROUTE))
            .addAction(0, "Navegar", open(context, AppLink.NAVIGATE))
            .addAction(0, "Entregado", deliver(context, d.id))
        if (Build.VERSION.SDK_INT >= 36) {
            // Live Update: Android 16 keeps it on top, on the lock screen and as a chip in the status bar.
            b.setStyle(NotificationCompat.ProgressStyle().setProgressSegments(listOf(NotificationCompat.ProgressStyle.Segment(total).setColor(0xFF0B7A55.toInt()))).setProgress(done))
                .setRequestPromotedOngoing(true).setShortCriticalText("$done/$total")
        } else {
            b.setProgress(total, done, false)
        }
        return b.build()
    }

    @SuppressLint("MissingPermission")
    fun announce(context: Context, d: DeliveryDto) {
        if (!canNotify(context)) return
        channels(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ARRIVAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF0B7A55.toInt())
            .setContentTitle("Has llegado")
            .setContentText(listOfNotNull(d.line1, d.city).filter { it.isNotEmpty() }.joinToString(" · "))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(open(context, AppLink.ROUTE))
            .addAction(0, "Entregado", deliver(context, d.id))
            .addAction(0, "No entregado", open(context, AppLink.FAILED, d.id))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ARRIVAL, n)
    }
}

class DeliveredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val stop = intent.getStringExtra("stop") ?: return
        val model = AppModel.get(context)
        val pending = goAsync()
        model.scope.launch {
            try { model.deliverFromOutside(stop) } finally { pending.finish() }
        }
    }
}

/** Close enough and slow enough: driving past on the avenue is not arriving. */
object Arrival {
    fun reached(distance: Double, accuracy: Float, speed: Float): Boolean = accuracy <= 65 && distance <= 60 && speed < 4
}

/**
 * Keeps the position while a route is driven, also with another app in front or the phone locked:
 * for the arrival notification and for the voice of Rutea's GPS. Positions are only compared here; they leave the phone
 * only on a company route and when the driver agreed to share them (see AppModel.moved).
 */
class RouteService : Service() {
    private lateinit var model: AppModel
    private var lastMove: Location? = null
    private val listener: (Location) -> Unit = ::moved

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        model = AppModel.get(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val r = model.route
        val d = r?.current
        val started = r != null && d != null && runCatching {
            ServiceCompat.startForeground(this, RoutePresence.ONGOING, RoutePresence.ongoing(this, r, d), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        }.isSuccess
        if (!started) { stopSelf(); return START_NOT_STICKY }
        model.location.addListener(listener)
        return START_NOT_STICKY
    }

    private fun moved(here: Location) {
        val last = lastMove
        if (last == null || here.distanceTo(last) >= 200) lastMove = here
        // Two hours in the same place: the route was left open. It starts again when the app is opened.
        else if (here.time - last.time > 2 * 3600_000L) { stopSelf(); return }

        model.moved(here)
        val d = model.route?.takeIf { it.status == RouteStatus.IN_PROGRESS }?.current ?: return
        val p = d.position ?: return
        if (!model.arrivalAlerts || announced == d.id) return
        if (!Arrival.reached(LatLng(here.latitude, here.longitude).meters(p), here.accuracy, here.speed)) return
        announced = d.id
        // The GPS screen already says it, with the same buttons.
        if (model.guidance.active && model.inFront) return
        arrived = d.id
        RoutePresence.announce(this, d)
    }

    override fun onDestroy() {
        model.location.removeListener(listener)
        running = false
        super.onDestroy()
    }

    companion object {
        private var running = false
        /** One notification per stop. */
        internal var announced: String? = null
        /** The stop whose arrival notification is up. */
        var arrived: String? = null

        fun start(context: Context) {
            if (running || !AppModel.get(context).inFront) return  // Android only lets it start from the foreground
            running = runCatching { context.startService(Intent(context, RouteService::class.java)) }.getOrNull() != null
        }

        fun stop(context: Context) {
            if (running) context.stopService(Intent(context, RouteService::class.java))
        }
    }
}

/** Home screen widget: the next stop and the progress of the day. */
class RouteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Read from the cache: the app may not be running.
        val r = runCatching { json.decodeFromString<RouteDto>(File(context.filesDir, "route.json").readText()) }.getOrNull()
        manager.updateAppWidget(ids, views(context, r))
    }

    companion object {
        fun refresh(context: Context, r: RouteDto?) {
            val m = AppWidgetManager.getInstance(context) ?: return
            val ids = m.getAppWidgetIds(ComponentName(context, RouteWidget::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(context, r))
        }

        private fun views(context: Context, r: RouteDto?): RemoteViews {
            val wide = fill(context, r, R.layout.widget_route)
            if (Build.VERSION.SDK_INT < 31) return wide
            return RemoteViews(mapOf(SizeF(110f, 100f) to fill(context, r, R.layout.widget_route_small), SizeF(230f, 100f) to wide))
        }

        private fun fill(context: Context, r: RouteDto?, layout: Int) = RemoteViews(context.packageName, layout).apply {
            val small = layout == R.layout.widget_route_small
            val d = r?.takeIf { it.status != RouteStatus.COMPLETED && it.status != RouteStatus.CANCELLED }?.current
            if (r == null || d == null) {
                setTextViewText(R.id.widget_small, "RUTEA")
                setTextViewText(R.id.widget_title, if (r == null || r.deliveries.isEmpty()) "Sin ruta hoy" else "Ruta terminada")
                setTextViewText(R.id.widget_detail, "Escanea tus etiquetas para empezar")
                setViewVisibility(R.id.widget_progress, View.GONE)
                setTextViewText(R.id.widget_button, "Escanear")
                setOnClickPendingIntent(R.id.widget_button, RoutePresence.open(context, AppLink.SCAN))
            } else {
                val total = r.deliveries.size
                val done = r.deliveries.count { !it.status.isOpen }
                setTextViewText(R.id.widget_small, if (small) "$done/$total" else "SIGUIENTE · $done DE $total HECHAS")
                setTextViewText(R.id.widget_title, d.streetLine)
                setTextViewText(R.id.widget_detail, listOfNotNull(d.city, d.etaAt?.let { "≈ ${Fmt.time(it)}" }, d.legDistanceM?.takeIf { !small }?.let { Fmt.distance(it) }).joinToString(" · "))
                setViewVisibility(R.id.widget_progress, View.VISIBLE)
                setProgressBar(R.id.widget_progress, total, done, false)
                val started = r.status == RouteStatus.IN_PROGRESS
                setTextViewText(R.id.widget_button, if (started) "Navegar" else "Ver ruta")
                setOnClickPendingIntent(R.id.widget_button, RoutePresence.open(context, if (started) AppLink.NAVIGATE else AppLink.ROUTE))
            }
            setOnClickPendingIntent(R.id.widget_root, RoutePresence.open(context, AppLink.ROUTE))
        }
    }
}
