package app.rutea.android.ui

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.rutea.android.R as Res
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Opening animation (same as iOS SplashView): the route draws itself, a parcel travels along it
 * and is "delivered" into the Rutea pin, then the name appears. Studio NoobPerdido's glasses at the foot.
 */
@Composable
fun SplashScreen(onFinish: () -> Unit) {
    val context = LocalContext.current
    val reduceMotion = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val duration = 2100L
    var elapsed by remember { mutableLongStateOf(if (reduceMotion) duration else 0L) }
    LaunchedEffect(Unit) {
        if (reduceMotion) { kotlinx.coroutines.delay(800); onFinish(); return@LaunchedEffect }
        val start = withFrameMillis { it }
        while (elapsed < duration) elapsed = withFrameMillis { it } - start
        onFinish()
    }
    val dens = LocalDensity.current.density
    val e = elapsed / 1000.0
    val travel = ease(clamp(e / 0.95))
    val drop = clamp((e - 0.95) / 0.25)
    val pop = clamp((e - 1.1) / 0.35)
    val name = ease(clamp((e - 1.15) / 0.45))

    Column(
        Modifier.fillMaxSize().background(R.background).navigationBarsPadding().semantics { contentDescription = "Rutea, de Studio NoobPerdido" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(300.dp, 190.dp)) {
            val primary = R.primary
            // Route, drawn behind the parcel, and the starting point.
            Canvas(Modifier.fillMaxSize()) {
                val s = dens
                val path = Path().apply {
                    moveTo(P0.x * s, P0.y * s)
                    quadraticTo(P1.x * s, P1.y * s, P2.x * s, P2.y * s)
                }
                val measure = PathMeasure().apply { setPath(path, false) }
                val part = Path()
                measure.getSegment(0f, measure.length * travel, part, true)
                drawPath(
                    part, primary.copy(alpha = 0.55f * (1 - pop * 0.6f)),
                    style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, 10.dp.toPx()))),
                )
                drawCircle(primary.copy(alpha = 0.35f), 6.dp.toPx(), Offset(P0.x * s, P0.y * s))
                // Delivery ring.
                if (pop > 0) drawCircle(RuteaColors.mint.copy(alpha = (1 - pop) * 0.8f), 48.dp.toPx() * (1 + pop * 0.7f), Offset(PIN.x * s, PIN.y * s), style = Stroke(3.dp.toPx()))
            }
            val bump = sin(pop * PI).toFloat()
            AppMark(
                92.dp,
                Modifier.at(PIN, 92).scale(1 + bump * 0.14f)
                    .shadow((14 + 10 * bump).dp, androidx.compose.foundation.shape.RoundedCornerShape(20.dp), ambientColor = RuteaColors.mint, spotColor = RuteaColors.mint),
            )
            // Parcel.
            val pos = if (drop > 0) mix(P2, PIN, ease(drop)) else point(travel)
            Icon(
                Icons.Filled.Inventory2, null, tint = primary,
                modifier = Modifier.at(pos, 32).rotate(-18 * (1 - travel)).scale(1 - drop * 0.75f).alpha(1 - drop),
            )
        }
        Column(
            Modifier.padding(top = 8.dp).alpha(name).offset { IntOffset(0, ((1 - name) * 12 * dens).roundToInt()) },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Rutea", style = ts(42, FontWeight.Black, R.ink))
            Text("Reparte más. Conduce menos.", style = ts(16, FontWeight.Medium, R.muted))
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(bottom = 18.dp).alpha(0.35f + 0.65f * name), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(Res.drawable.studio_mark), null, Modifier.width(72.dp))
            Spacer(Modifier.size(6.dp))
            Text("Studio NoobPerdido", style = ts(12, FontWeight.SemiBold, R.muted))
        }
    }
}

private data class Pt(val x: Float, val y: Float)

// Geometry: points inside the 300×190 scene (dp), as in iOS.
private val P0 = Pt(24f, 160f)
private val P1 = Pt(70f, 30f)
private val P2 = Pt(176f, 104f)
private val PIN = Pt(226f, 92f)

private fun point(t: Float): Pt {
    val u = 1 - t
    return Pt(u * u * P0.x + 2 * u * t * P1.x + t * t * P2.x, u * u * P0.y + 2 * u * t * P1.y + t * t * P2.y)
}

private fun mix(a: Pt, b: Pt, t: Float) = Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
private fun clamp(x: Double) = min(maxOf(x, 0.0), 1.0).toFloat()
private fun ease(t: Float) = if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).toDouble().pow(3.0).toFloat() / 2

/** Centers a view of `size` dp on a scene point. */
private fun Modifier.at(p: Pt, size: Int) = this.offset((p.x - size / 2f).dp, (p.y - size / 2f).dp).size(size.dp)
