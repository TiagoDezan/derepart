package app.rutea.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rutea.android.core.AppModel
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.Fmt
import app.rutea.android.core.OptimizationMode
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.PlanLimits
import app.rutea.android.core.RouteDto
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.isLate
import app.rutea.android.core.window
import kotlinx.coroutines.launch

/** Plan screen: map, route profile, totals vs. original order, list of stops and "Empezar". */
@Composable
fun RoutePlanScreen(model: AppModel, onBack: () -> Unit, onStart: () -> Unit, openScanner: () -> Unit) {
    val route = model.route ?: return
    var mode by remember(route.id) { mutableStateOf(route.optimizationMode) }
    var cameraTick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var details by remember { mutableStateOf<DeliveryDto?>(null) }
    // The limits of the free plan are not for the routes of a company.
    val isPro = model.store.isPro || route.company != null
    /** Without a plan, or with one that no longer holds. */
    fun needsPlan(): Boolean {
        val r = model.route ?: return false
        return !r.isOptimized || r.plan?.stale != false || model.firstStop?.let { it.id != r.current?.id } == true
    }
    /** Distances and times of the driver's own order. */
    suspend fun measure(): Boolean = model.optimize(model.route?.optimizationMode ?: mode, isPro, keepOrder = true).also { cameraTick++ }
    /** null: back to the order the app suggests. */
    fun begin(d: DeliveryDto?) {
        if (d?.id == model.firstStop?.id) return
        model.chooseFirstStop(d)
        scope.launch { if (model.isFree) measure() else { model.optimize(mode, isPro); cameraTick++ } }
    }

    Column(Modifier.fillMaxSize().background(R.background)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                RouteMap(route, Modifier.fillMaxSize(), cameraTick = cameraTick)
                Box(Modifier.statusBarsPadding().padding(start = 16.dp, top = 12.dp)) {
                    CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Volver", onClick = onBack)
                }
            }
            Column(
                Modifier.offset(y = (-28).dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(R.background).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ModePicker(mode.takeIf { !model.isFree }, isPro, enabled = !model.busy) { m ->
                    when {
                        m == null -> if (!model.isFree) { model.chooseFree(true); if (needsPlan()) scope.launch { measure() } }
                        !isPro && m !in PlanLimits.freeModes -> model.paywall = PaywallReason.MODE
                        else -> { mode = m; model.chooseFree(false) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StartPointCard(model)
                    VehicleCard(model)
                    if (route.openCount > 1) FirstStopCard(model) { begin(it) }
                }
                Totals(route, model.isFree)
                LateNotice(route)
                StopList(route, onFirst = { begin(it) }, onOpen = { details = it }, onRemove = { d -> scope.launch { model.removeDelivery(d) } }, openScanner = openScanner)
            }
        }
        // Bottom bar: opaque, above the system navigation bar.
        val needsOptimize = !model.isFree && (needsPlan() || route.optimizationMode != mode || model.planKeepsOrder)
        Box(Modifier.fillMaxWidth().background(R.background).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
            PrimaryButton(if (needsOptimize) "Optimizar ruta" else "Empezar ruta", loading = model.busy) {
                scope.launch {
                    if (needsOptimize) {
                        model.optimize(mode, isPro)
                        cameraTick++
                    } else {
                        if (needsPlan() && !measure()) return@launch
                        model.startRoute()
                        if (model.route?.status == RouteStatus.IN_PROGRESS) onStart()
                    }
                }
            }
        }
    }
    details?.let { StopDetails(model, it) { details = null } }
}

/** null is "Libre": the driver decides the order. */
@Composable
private fun ModePicker(mode: OptimizationMode?, isPro: Boolean, enabled: Boolean, onPick: (OptimizationMode?) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.surface2).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        (OptimizationMode.entries.reversed() + null).forEach { m ->
            val locked = m != null && !isPro && m !in PlanLimits.freeModes
            val on = mode == m
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp)
                    .then(if (on) Modifier.shadow(2.dp, RoundedCornerShape(10.dp)) else Modifier)
                    .clip(RoundedCornerShape(10.dp)).background(if (on) R.surface else Color.Transparent)
                    .semantics { selected = on }.clickable(enabled = enabled) { onPick(m) }.padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    m?.label ?: "Libre", Modifier.weight(1f, fill = false), style = ts(13, FontWeight.SemiBold, R.ink), maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
                )
                if (locked) { Spacer(Modifier.size(3.dp)); Icon(Icons.Filled.Lock, "Pro", tint = R.ink, modifier = Modifier.size(10.dp)) }
            }
        }
    }
}

@Composable
private fun Totals(r: RouteDto, free: Boolean) {
    Card(padding = 14.dp) {
        val plan = r.plan
        if (plan != null && !plan.stale) {
            Row(verticalAlignment = Alignment.Top) {
                Metric(Fmt.distance(plan.totals.distanceM), "distancia")
                Metric(Fmt.duration(plan.totals.durationS), "en ruta")
                val c = plan.comparison
                if (c != null && c.baseline.distanceM > c.optimized.distanceM) {
                    Metric("−${Fmt.distance(c.baseline.distanceM - c.optimized.distanceM)}", "ahorrados", R.success)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, null, tint = R.softInk, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(
                    if (free) "Tú decides el orden: elige la primera parada y sal cuando quieras." else if (r.isOptimized) "Hay cambios: vuelve a optimizar." else "Pulsa «Optimizar» para ordenar las ${r.deliveries.size} paradas.",
                    style = ts(15, FontWeight.Medium, R.ink),
                )
            }
        }
    }
}

@Composable
private fun LateNotice(r: RouteDto) {
    val late = if (r.plan?.stale == false) r.deliveries.count { it.isLate } else 0
    if (late == 0) return
    Text(
        (if (late == 1) "1 parada queda fuera de su franja horaria." else "$late paradas quedan fuera de su franja horaria.") + " Sal antes o cambia el orden.",
        style = ts(14, FontWeight.SemiBold, R.warnInk),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.warnBg).padding(12.dp),
    )
}

@Composable
private fun RowScope.Metric(value: String, label: String, color: Color = R.ink) {
    Column(Modifier.weight(1f)) {
        Text(value, style = ts(20, FontWeight.Black, color), maxLines = 1)
        Text(label, style = ts(12, color = R.muted))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StopList(r: RouteDto, onFirst: (DeliveryDto) -> Unit, onOpen: (DeliveryDto) -> Unit, onRemove: (DeliveryDto) -> Unit, openScanner: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.clip(shape).background(R.surface).border(1.dp, R.line, shape)) {
        r.ordered.forEachIndexed { idx, d ->
            var menu by remember { mutableStateOf(false) }
            Box {
                Row(
                    Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(d) }, onLongClick = { menu = true }).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StopDot(d.sequence ?: (idx + 1), d.status, d.priority)
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.line1, style = ts(15, FontWeight.SemiBold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(d.city, d.priority.takeIf { it != app.rutea.android.core.Priority.NORMAL }?.label, d.window.label, d.etaAt?.let { Fmt.time(it) }).joinToString(" · "),
                            style = ts(13, color = R.muted),
                        )
                        if (d.isLate && r.plan?.stale == false) Text("Llegas fuera de la franja", style = ts(13, FontWeight.SemiBold, R.warnInk))
                    }
                    if (!d.status.isOpen) Text(d.status.label, style = ts(12, FontWeight.SemiBold, R.muted))
                }
                DropdownMenu(menu, { menu = false }) {
                    if (d.status.isOpen) DropdownMenuItem(
                        text = { Text("Empezar por esta parada") }, leadingIcon = { Icon(Icons.Filled.Flag, null) },
                        onClick = { menu = false; onFirst(d) },
                    )
                    DropdownMenuItem(
                        text = { Text("Quitar parada", color = R.danger) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = R.danger) },
                        onClick = { menu = false; onRemove(d) },
                    )
                }
            }
            if (idx < r.deliveries.size - 1) HorizontalDivider(Modifier.padding(start = 52.dp), color = R.line)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = openScanner),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, null, tint = R.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Añadir paradas", style = ts(15, FontWeight.SemiBold, R.primary))
        }
    }
}
