package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.rutea.android.core.AppModel
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.Fmt
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.PlanLimits
import app.rutea.android.core.Priority
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.StatsDto
import kotlinx.coroutines.delay

@Composable
fun HoyScreen(model: AppModel, path: SnapshotStateList<HoyRoute>, covered: Boolean, openScanner: () -> Unit) {
    when (path.lastOrNull()) {
        HoyRoute.PLAN -> RoutePlanScreen(model, onBack = { path.removeAt(path.lastIndex) }, onStart = { path.clear(); path += HoyRoute.DRIVE }, openScanner = openScanner)
        HoyRoute.DRIVE -> DeliveryModeScreen(model, onBack = { path.removeAt(path.lastIndex) })
        null -> HoyHome(model, covered, openScanner, navigate = { path += it })
    }
}

@Composable
private fun HoyHome(model: AppModel, covered: Boolean, openScanner: () -> Unit, navigate: (HoyRoute) -> Unit) {
    var stats by remember { mutableStateOf<StatsDto?>(null) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(model.session, model.route?.deliveriesDone) { stats = runCatching { model.backend.stats() }.getOrNull() }
    // Now and then, with nothing on top of Hoy: the Pro plans.
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { resumed = true; onPauseOrDispose { resumed = false } }
    val quiet = resumed && !covered && !adding && !model.splashing
    LaunchedEffect(quiet, model.store.checked, model.store.plans.isEmpty()) {
        if (!quiet) return@LaunchedEffect
        delay(1_000)
        if (model.offersPro()) model.paywall = PaywallReason.SETTINGS
    }
    val r = model.route
    val isPro = model.store.isPro

    Column(
        Modifier.fillMaxSize().background(R.background).statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Fmt.today(), style = ts(14, FontWeight.Medium, R.muted))
                Text("Hoy", style = ts(34, FontWeight.Black, R.ink))
            }
            when {
                isPro -> Pill("PRO", R.soft, R.softInk)
                model.session == AppModel.Session.DEMO -> Pill("DEMO")
            }
        }

        // Route of the day.
        val hasStops = r != null && r.deliveries.isNotEmpty()
        val inProgress = r?.status == RouteStatus.IN_PROGRESS
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(R.primary).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val on = R.onPrimary
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("RUTA DE HOY", style = ts(13, FontWeight.Bold, on.copy(alpha = 0.85f)))
                    Text(r?.name ?: "Sin ruta todavía", style = ts(22, FontWeight.Bold, on), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r?.company?.let { c ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.Business, null, tint = on, modifier = Modifier.size(16.dp))
                            Text(c.name, style = ts(14, FontWeight.SemiBold, on), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (r != null) Text(
                    r.status.label, style = ts(13, FontWeight.SemiBold, on),
                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.2f)).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Row {
                Stat("${r?.deliveries?.size ?: 0}", "paradas", on)
                Stat(r?.plan?.let { "≈ ${Fmt.distance(it.totals.distanceM)}" } ?: "—", "estimado", on)
                Stat(r?.plan?.let { "≈ ${Fmt.duration(it.totals.durationS)}" } ?: "—", "en ruta", on)
            }
            val (title, icon) = when {
                !hasStops -> "Escanear etiquetas" to Icons.Filled.CenterFocusWeak
                inProgress -> "Seguir repartiendo" to Icons.Filled.PlayArrow
                else -> "Optimizar y empezar" to Icons.Filled.Navigation
            }
            PrimaryButton(title, icon = icon, color = R.surface, foreground = R.primary, height = 52.dp) {
                if (!hasStops) openScanner() else navigate(if (inProgress) HoyRoute.DRIVE else HoyRoute.PLAN)
            }
        }

        CompanyHoySection(model)

        Column(Modifier.clip(RoundedCornerShape(20.dp)).background(R.surface).border(1.dp, R.line, RoundedCornerShape(20.dp))) {
            HoyRow(Icons.Filled.Add, "Añadir dirección", "Escribir o buscar una dirección") { adding = true }
            HorizontalDivider(color = R.line)
            HoyRow(
                Icons.Filled.ShowChart, "Ahorro acumulado",
                stats?.takeIf { it.savedDistanceKm > 0 }?.let { "≈ ${Fmt.distance(it.savedDistanceKm * 1000)} menos · ${it.deliveriesDone} entregas" }
                    ?: "Se calcula al optimizar tu primera ruta",
                null,
            )
        }

        if (!isPro) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(R.surface).border(1.dp, R.line, RoundedCornerShape(20.dp))
                    .clickable { model.paywall = app.rutea.android.core.PaywallReason.SETTINGS }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(RuteaColors.mint), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = RuteaColors.onMint)
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Plan gratuito: hasta ${PlanLimits.FREE_STOPS} paradas", style = ts(15, FontWeight.Bold, R.ink))
                    Text("Con Rutea Pro, paradas ilimitadas", style = ts(13, color = R.muted))
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = R.muted)
            }
        }
        Spacer(Modifier.size(8.dp))
    }
    if (adding) AddAddressSheet(model) { adding = false }
}

@Composable
private fun RowScope.Stat(value: String, label: String, color: Color) {
    Column(Modifier.weight(1f)) {
        Text(value, style = ts(22, FontWeight.Black, color), maxLines = 1)
        Text(label, style = ts(13, color = color.copy(alpha = 0.85f)))
    }
}

@Composable
private fun HoyRow(icon: ImageVector, title: String, detail: String, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(R.soft), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = R.softInk)
        }
        Spacer(Modifier.size(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = ts(15, FontWeight.Bold, R.ink))
            Text(detail, style = ts(13, color = R.muted))
        }
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = R.muted)
    }
}

/** Numbered stop marker used in lists. */
@Composable
fun StopDot(number: Int, status: DeliveryStatus, priority: Priority, current: Boolean = false) {
    val bg = when {
        current -> RuteaColors.mint
        status == DeliveryStatus.DELIVERED -> Color(0xFF12805C)
        status == DeliveryStatus.FAILED -> Color(0xFFC42B1C)
        status == DeliveryStatus.SKIPPED -> Color(0xFF9AA5A1)
        priority == Priority.URGENT -> Color(0xFFB45309)
        else -> Color(0xFF0B7A55)
    }
    val size = if (current) 36.dp else 26.dp
    Box(
        Modifier.size(size).clip(CircleShape).background(bg).border(if (current) 3.dp else 2.dp, if (current) RuteaColors.night else Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text("$number", style = ts(if (current) 15 else 12, FontWeight.Black, if (current) RuteaColors.onMint else Color.White)) }
}

@Composable
fun MinTouch(content: @Composable () -> Unit) = Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) { content() }
