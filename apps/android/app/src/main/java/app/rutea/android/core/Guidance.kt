package app.rutea.android.core

import android.content.Context
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.rutea.android.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** POST /api/directions. Each step starts with its maneuver and then runs `distanceM` along `road`. */
@Serializable
data class DirectionsDto(val distanceM: Double, val durationS: Double, val geometry: String, val steps: List<Step>) {
    @Serializable
    data class Step(
        val type: String, val modifier: String? = null, val road: String? = null, val exit: Int? = null,
        val distanceM: Double, val lat: Double, val lng: Double,
    )
}

enum class ManeuverIcon { STRAIGHT, SLIGHT_LEFT, LEFT, SLIGHT_RIGHT, RIGHT, U_TURN, ROUNDABOUT, ARRIVE }

/** The geometry of a calculated route: where each maneuver is and how far along the driver is (same as iOS GuidancePath). */
class GuidancePath(val points: List<LatLng>, val time: Double, steps: List<DirectionsDto.Step>) {
    class Maneuver(val id: Int, /** Meters from the start of the route. */ val at: Double, val text: String, val icon: ManeuverIcon)

    private val along = DoubleArray(points.size)
    val length: Double get() = along.last()
    val maneuvers: List<Maneuver>

    init {
        for (i in 1 until points.size) along[i] = along[i - 1] + points[i - 1].meters(points[i])
        var at = 0.0
        maneuvers = buildList {
            steps.forEachIndexed { i, s ->
                // Looked up on the line and not summed: the sums drift a few meters in long routes.
                if (i > 0) at = if (i == steps.lastIndex) length else locate(LatLng(s.lat, s.lng), at).progress
                Directions.text(s)?.let { (text, icon) -> add(Maneuver(i, at, text, icon)) }
            }
        }
    }

    data class Spot(val progress: Double, val offset: Double)

    /**
     * The closest place on the route, looking first around where the driver was, so that a road
     * used twice doesn't make the guidance jump ahead.
     */
    fun locate(c: LatLng, from: Double): Spot {
        val near = closest(c) { it >= from - 100 && it <= from + 1500 }
        if (near != null && near.offset < 45) return near
        return closest(c) { it >= from - 100 } ?: near ?: Spot(from, Double.POSITIVE_INFINITY)
    }

    private fun closest(c: LatLng, valid: (Double) -> Boolean): Spot? {
        val kx = 111_320 * cos(c.lat * PI / 180)
        val ky = 110_540.0
        var best: Spot? = null
        for (i in 1 until points.size) {
            if (!valid(along[i]) && !valid(along[i - 1])) continue
            val ax = (points[i - 1].lng - c.lng) * kx
            val ay = (points[i - 1].lat - c.lat) * ky
            val dx = (points[i].lng - points[i - 1].lng) * kx
            val dy = (points[i].lat - points[i - 1].lat) * ky
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) min(1.0, max(0.0, -(ax * dx + ay * dy) / len2)) else 0.0
            val offset = hypot(ax + t * dx, ay + t * dy)
            if (offset < (best?.offset ?: Double.POSITIVE_INFINITY)) best = Spot(along[i - 1] + t * (along[i] - along[i - 1]), offset)
        }
        return best
    }
}

/** Spanish sentences for the server's maneuvers (OSRM vocabulary). */
object Directions {
    private val ordinals = listOf("", "primera", "segunda", "tercera", "cuarta", "quinta", "sexta", "séptima", "octava")

    /** null when there is nothing to do: the road only changes its name, or the roundabout was already explained. */
    fun text(s: DirectionsDto.Step): Pair<String, ManeuverIcon>? {
        val road = s.road?.takeIf { it.isNotBlank() }
        val onto = road?.let { " por $it" }.orEmpty()
        val m = s.modifier.orEmpty()
        val icon = when (m) {
            "left", "sharp left" -> ManeuverIcon.LEFT
            "right", "sharp right" -> ManeuverIcon.RIGHT
            "slight left" -> ManeuverIcon.SLIGHT_LEFT
            "slight right" -> ManeuverIcon.SLIGHT_RIGHT
            "uturn" -> ManeuverIcon.U_TURN
            else -> ManeuverIcon.STRAIGHT
        }
        val side = if (m.endsWith("left")) "izquierda" else "derecha"
        return when (s.type) {
            "depart", "new name", "notification", "use lane", "exit roundabout", "exit rotary" -> null
            "arrive" -> "Llegas a tu destino" to ManeuverIcon.ARRIVE
            "roundabout", "rotary", "roundabout turn" -> {
                val exit = ordinals.getOrNull(s.exit ?: 0)?.takeIf { it.isNotEmpty() }
                (if (exit != null) "En la rotonda, toma la $exit salida$onto" else "En la rotonda, continúa$onto") to ManeuverIcon.ROUNDABOUT
            }
            "on ramp" -> "Entra en la vía rápida por la $side${road?.let { ", $it" }.orEmpty()}" to icon
            "off ramp" -> "Toma la salida de la $side$onto" to icon
            "merge" -> "Incorpórate por la $side$onto" to icon
            "fork" -> (if (m == "straight") "Sigue recto$onto" else "Mantente a la $side$onto") to icon
            else -> when (m) {
                "uturn" -> "Cambia de sentido$onto" to icon
                "straight" -> if (s.type == "continue") null else "Sigue recto$onto" to icon
                "slight left", "slight right" -> "Gira ligeramente a la $side$onto" to icon
                "" -> null
                else -> "Gira a la $side$onto" to icon
            }
        }
    }

    /** "300 metros": rounded the way a person would say it, in words the voice reads well. */
    fun spoken(meters: Double): String {
        if (meters < 1000) {
            val step = if (meters < 100) 10 else 50
            return "${max(10, (meters / step).roundToInt() * step)} metros"
        }
        val km = (meters / 100).roundToInt() / 10.0
        return if (km == 1.0) "1 kilómetro" else "${if (km % 1 == 0.0) "${km.toInt()}" else Fmt.number1(km)} kilómetros"
    }
}

/** Rutea's own GPS: turn-by-turn guidance to one stop. */
class Guidance(context: Context, private val scope: CoroutineScope, private val directions: suspend (LatLng, LatLng) -> DirectionsDto) {
    enum class State { IDLE, LOADING, GUIDING, ARRIVED, FAILED }

    private val prefs = context.getSharedPreferences("rutea", Context.MODE_PRIVATE)
    private val voice = GuidanceVoice(context)

    var state by mutableStateOf(State.IDLE); private set
    var path by mutableStateOf<GuidancePath?>(null); private set
    /** The next maneuver and how far it is. */
    var maneuver by mutableStateOf<GuidancePath.Maneuver?>(null); private set
    var distanceToManeuver by mutableDoubleStateOf(0.0); private set
    var remainingDistance by mutableDoubleStateOf(0.0); private set
    var remainingTime by mutableDoubleStateOf(0.0); private set
    var muted by mutableStateOf(prefs.getBoolean("gpsMuted", false)); private set

    private var destination: DeliveryDto? = null
    private var progress = 0.0
    private var offRouteCount = 0
    /** How far the driver was from the road when the route was calculated (a car park, a farm); null once on it. */
    private var startOffset: Double? = null
    private var lastRequest = 0L
    private var request: Job? = null
    private val spoken = mutableSetOf<String>()

    val stopId: String? get() = destination?.id
    val eta: Instant get() = Instant.now().plusSeconds(remainingTime.toLong())
    /** The arrival notification isn't needed on top of the GPS. */
    val active: Boolean get() = destination != null

    fun toggleMute() {
        muted = !muted
        prefs.edit().putBoolean("gpsMuted", muted).apply()
        if (muted) voice.stop()
    }

    /** Guides to `stop`; the same stop again changes nothing. */
    fun guide(stop: DeliveryDto?, here: Location?) {
        if (stop?.position == null) return end()
        if (stop.id == destination?.id && state != State.FAILED) return
        destination = stop
        request?.cancel()
        request = null
        voice.stop()
        reset()
        state = State.LOADING
        here?.let(::calculate)
    }

    fun end() {
        if (destination == null) return
        request?.cancel()
        voice.release()
        destination = null
        reset()
        state = State.IDLE
    }

    fun retry(here: Location?) {
        state = State.LOADING
        here?.let(::calculate)
    }

    private fun reset() {
        path = null; maneuver = null; progress = 0.0; offRouteCount = 0; startOffset = null; spoken.clear()
        remainingDistance = 0.0; remainingTime = 0.0; distanceToManeuver = 0.0
    }

    private fun calculate(here: Location) {
        val to = destination?.position ?: return
        request?.cancel()
        lastRequest = now()
        request = scope.launch {
            val p = try {
                val d = directions(LatLng(here.latitude, here.longitude), to)
                GuidancePath(Polyline.decode(d.geometry), d.durationS, d.steps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.w("RuteaGPS", "directions", e)
                // Keep the old path if there is one: without network it is still the best guide.
                if (path == null) state = State.FAILED
                return@launch
            }
            reset()
            path = p
            startOffset = p.locate(LatLng(here.latitude, here.longitude), 0.0).offset
            state = State.GUIDING
            moved(here)
        }
    }

    fun moved(here: Location) {
        val d = destination ?: return
        if (here.accuracy > 100) return
        if (state == State.LOADING && (request == null || now() - lastRequest > 15_000)) return calculate(here)
        val path = path
        if (state != State.GUIDING || path == null) return

        val c = LatLng(here.latitude, here.longitude)
        val spot = path.locate(c, progress)
        if (spot.offset < 45) startOffset = null
        if (spot.offset > maxOf(45.0, here.accuracy * 1.5, startOffset?.let { it + 30 } ?: 0.0)) {
            offRouteCount++
            if (offRouteCount >= 3 && now() - lastRequest > 10_000) { offRouteCount = 0; calculate(here) }
            return
        }
        offRouteCount = 0
        progress = max(progress - 30, spot.progress)
        remainingDistance = max(0.0, path.length - progress)
        remainingTime = if (path.length > 0) path.time * remainingDistance / path.length else 0.0

        if (remainingDistance < 30 || c.meters(d.position!!) < 25) {
            state = State.ARRIVED
            say("arrived", "Has llegado a ${d.streetLine}")
            return
        }
        val m = path.maneuvers.firstOrNull { it.at > progress + 3 }
        maneuver = m ?: return
        distanceToManeuver = m.at - progress
        announce(m, if (here.hasSpeed()) here.speed.toDouble() else 0.0)
    }

    /** Far, near and now; the faster, the earlier. Each is said once. */
    private fun announce(m: GuidancePath.Maneuver, speed: Double) {
        if (m.icon == ManeuverIcon.ARRIVE) return  // "Has llegado" says it
        val now = max(25.0, speed * 3); val near = max(130.0, speed * 13); val far = max(500.0, speed * 40)
        val left = distanceToManeuver
        val text = m.text.replaceFirstChar { it.lowercase() }
        when {
            left <= now -> say("${m.id}.now", m.text, "${m.id}.near", "${m.id}.far")
            left <= near && left > now * 1.4 -> say("${m.id}.near", "En ${Directions.spoken(left)}, $text", "${m.id}.far")
            left <= far && left > near * 2 -> say("${m.id}.far", "En ${Directions.spoken(left)}, $text")
        }
    }

    private fun say(key: String, text: String, vararg marks: String) {
        if (!spoken.add(key)) return
        spoken += marks
        if (!muted) voice.say(text)
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()
}

/** Spoken directions over the driver's music. */
private class GuidanceVoice(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var waiting: String? = null

    fun say(text: String) {
        if (BuildConfig.DEBUG) Log.i("RuteaGPS", "say: $text")
        if (tts == null) {
            waiting = text
            tts = TextToSpeech(context) { status ->
                if (status != TextToSpeech.SUCCESS) return@TextToSpeech
                tts?.apply {
                    language = Fmt.es
                    setAudioAttributes(attributes)
                    setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { audio.abandonAudioFocusRequest(focus) }
                        override fun onStop(id: String?, interrupted: Boolean) { audio.abandonAudioFocusRequest(focus) }
                        @Deprecated("Deprecated in Java") override fun onError(id: String?) { audio.abandonAudioFocusRequest(focus) }
                    })
                }
                ready = true
                waiting?.let(::speak)
                waiting = null
            }
        } else if (ready) speak(text) else waiting = text
    }

    private fun speak(text: String) {
        audio.requestAudioFocus(focus)
        // The newest instruction is the one that counts.
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "gps")
    }

    fun stop() { waiting = null; tts?.stop() }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
        audio.abandonAudioFocusRequest(focus)
    }
}

fun LatLng.meters(o: LatLng): Double {
    val kx = 111_320 * cos((lat + o.lat) / 2 * PI / 180)
    return hypot((o.lng - lng) * kx, (o.lat - lat) * 110_540)
}

fun LatLng.bearing(o: LatLng): Double {
    val r = PI / 180
    val dl = (o.lng - lng) * r
    return atan2(sin(dl) * cos(o.lat * r), cos(lat * r) * sin(o.lat * r) - sin(lat * r) * cos(o.lat * r) * cos(dl)) / r
}
