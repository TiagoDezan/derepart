package app.rutea.android.ui

import android.Manifest
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.ClientEvent
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.FailureReason
import app.rutea.android.core.Fmt
import app.rutea.android.core.Priority
import app.rutea.android.core.RouteDto
import kotlinx.coroutines.launch

/** Driving mode: one stop at a time, big buttons, map preview that opens the full-screen GPS map. */
@Composable
fun DeliveryModeScreen(model: AppModel, onBack: () -> Unit) {
    val route = model.route ?: return
    var fullMap by remember { mutableStateOf(false) }
    var failing by remember { mutableStateOf<DeliveryDto?>(null) }
    var confirmFinish by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Location for the GPS map and "recalcular desde aquí".
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        if (!model.location.granted) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    val d = route.current
    when {
        // Landscape: the GPS map with the stop in a side panel.
        d != null && landscape -> FullMapScreen(model, embedded = true, onClose = onBack, onFail = { failing = it })
        fullMap -> {
            BackHandler { fullMap = false }
            FullMapScreen(model, embedded = false, onClose = { fullMap = false }, onFail = { failing = it })
        }
        d != null -> StopCard(model, route, d, onBack, onMap = { fullMap = true }, onFail = { failing = it }, onFinish = { confirmFinish = true },
            onRecalc = { scope.launch { model.optimize(route.optimizationMode, model.store.isPro, fromHere = true) } })
        else -> Finished(route) { scope.launch { model.complete(); onBack() } }
    }

    failing?.let { f ->
        AlertDialog(
            onDismissRequest = { failing = null },
            title = { Text("¿Por qué no se ha entregado?") },
            text = {
                Column {
                    FailureReason.entries.forEach { reason ->
                        Text(
                            reason.label, style = ts(16, FontWeight.Medium, R.ink),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { model.mark(f, ClientEvent.Kind.DELIVERY_FAILED, reason); failing = null }.padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton({ failing = null }) { Text("Cancelar") } },
        )
    }
    if (confirmFinish) {
        AlertDialog(
            onDismissRequest = { confirmFinish = false },
            title = { Text("¿Terminar la ruta?") },
            text = { Text("Las paradas pendientes se marcarán como saltadas.") },
            confirmButton = { TextButton({ confirmFinish = false; scope.launch { model.complete(); onBack() } }) { Text("Terminar ruta", color = R.danger) } },
            dismissButton = { TextButton({ confirmFinish = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun StopCard(
    model: AppModel, route: RouteDto, d: DeliveryDto, onBack: () -> Unit, onMap: () -> Unit,
    onFail: (DeliveryDto) -> Unit, onFinish: () -> Unit, onRecalc: () -> Unit,
) {
    val context = LocalContext.current
    val done = route.deliveries.count { !it.status.isOpen }
    val index = route.ordered.indexOfFirst { it.id == d.id } + 1
    var menu by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(R.background).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIconButton(Icons.AutoMirrored.Filled.List, "Lista de paradas", onClick = onBack)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row {
                    Text("Parada $index de ${route.deliveries.size}", style = ts(13, FontWeight.SemiBold, R.ink), modifier = Modifier.weight(1f))
                    Text("$done hechas", style = ts(13, FontWeight.SemiBold, R.muted))
                }
                LinearProgressIndicator(
                    progress = { done.toFloat() / maxOf(route.deliveries.size, 1) }, Modifier.fillMaxWidth().clip(CircleShape),
                    color = RuteaColors.mint, trackColor = R.surface2,
                )
            }
            Box {
                CircleIconButton(Icons.Filled.MoreHoriz, "Más opciones") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Recalcular desde aquí") }, { menu = false; onRecalc() }, leadingIcon = { Icon(Icons.Filled.Refresh, null) })
                    DropdownMenuItem({ Text("Terminar ruta", color = R.danger) }, { menu = false; onFinish() }, leadingIcon = { Icon(Icons.Filled.Flag, null, tint = R.danger) })
                }
            }
        }

        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(22.dp))) {
            RouteMap(route, Modifier.fillMaxSize(), highlight = d.id, interactive = false)
            Box(Modifier.matchParentSize().clickable(onClickLabel = "Ver mapa a pantalla completa", onClick = onMap))
            Row(
                Modifier.align(Alignment.BottomEnd).padding(12.dp).clip(CircleShape).background(RuteaColors.night).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.OpenInFull, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Ver mapa", style = ts(14, FontWeight.Bold, Color.White))
            }
        }

        Card(padding = 18.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (d.priority != Priority.NORMAL || d.timeWindowEnd != null) {
                        Pill(listOfNotNull(d.priority.takeIf { it != Priority.NORMAL }?.label, d.timeWindowEnd?.let { "hasta las $it" }).joinToString(" · "), R.warnBg, R.warnInk)
                    }
                    Spacer(Modifier.weight(1f))
                    if (d.etaAt != null) Text("llegada ≈ ${Fmt.time(d.etaAt)}", style = ts(14, FontWeight.SemiBold, R.muted))
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    d.recipientName?.let { Text(it, style = ts(26, FontWeight.Black, R.ink)) }
                    Text(d.line1, style = ts(18, FontWeight.Medium, R.ink))
                    Text(d.line2, style = ts(16, color = R.muted))
                    d.notes?.let { Text(it, style = ts(14, color = R.muted), modifier = Modifier.padding(top = 4.dp)) }
                }
                PrimaryButton(d.legDistanceM?.let { "Navegar · ${Fmt.distance(it)}" } ?: "Navegar", icon = Icons.Filled.Navigation) { model.navigate(context, d) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigAction("Entregado", Icons.Filled.Check, R.success, R.onSuccess, null, Modifier.weight(1f)) { model.mark(d, ClientEvent.Kind.DELIVERY_COMPLETED) }
            BigAction("No entregado", Icons.Filled.Close, R.dangerSoft, R.danger, R.danger, Modifier.weight(1f)) { onFail(d) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            d.phone?.let { phone -> SecondaryButton("Llamar", Modifier.weight(1f)) { model.call(context, phone) } }
            SecondaryButton("Saltar", Modifier.weight(1f)) { model.mark(d, ClientEvent.Kind.DELIVERY_SKIPPED) }
        }
        if (model.pendingEvents.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CloudUpload, null, tint = R.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("${model.pendingEvents.size} cambios pendientes de enviar", style = ts(13, color = R.muted))
            }
        }
    }
}

@Composable
private fun BigAction(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, bg: Color, fg: Color, border: Color?, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.heightIn(min = 104.dp).clip(shape).background(bg).then(if (border != null) Modifier.border(2.dp, border, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(32.dp))
        Spacer(Modifier.size(6.dp))
        Text(text, style = ts(18, FontWeight.Black, fg))
    }
}

@Composable
private fun Finished(route: RouteDto, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(R.background).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Spacer(Modifier.weight(1f))
        Icon(Icons.Filled.Verified, null, tint = RuteaColors.mint, modifier = Modifier.size(64.dp))
        Text("¡Ruta terminada!", style = ts(28, FontWeight.Black, R.ink))
        Text("${route.deliveries.count { it.status == DeliveryStatus.DELIVERED }} entregadas de ${route.deliveries.size}", style = ts(17, color = R.muted))
        val c = route.plan?.comparison
        if (c != null && c.baseline.distanceM > c.optimized.distanceM) {
            Text(
                "Has ahorrado ≈ ${Fmt.distance(c.baseline.distanceM - c.optimized.distanceM)} frente al orden original.",
                style = ts(15, FontWeight.SemiBold, R.softInk), textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.weight(1f))
        PrimaryButton("Cerrar la ruta", onClick = onClose)
    }
}

/**
 * Full-screen GPS map for driving mode: follows the driver (heading up), whole-route overview or
 * north up, with the next stop and the delivery buttons always at hand. In landscape the stop goes
 * to a side panel; `embedded` means it replaces the stop card (the close button goes back to the list).
 */
@Composable
fun FullMapScreen(model: AppModel, embedded: Boolean, onClose: () -> Unit, onFail: (DeliveryDto) -> Unit) {
    val route = model.route
    var camera by remember { mutableStateOf(MapCamera.FOLLOW) }
    var tick by remember { mutableIntStateOf(0) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val context = LocalContext.current
    DisposableEffect(Unit) {
        model.location.startUpdating()
        onDispose { model.location.stopUpdating() }
    }
    val d = route?.current

    Box(Modifier.fillMaxSize().background(R.background)) {
        RouteMap(route, Modifier.fillMaxSize(), highlight = d?.id, camera = camera, cameraTick = tick, showUser = true)

        val cameraButtons = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple(MapCamera.FOLLOW, Icons.Filled.MyLocation, "Seguir mi posición"),
                    Triple(MapCamera.OVERVIEW, Icons.Filled.Map, "Ver toda la ruta"),
                    Triple(MapCamera.NORTH, Icons.Filled.Explore, "Norte arriba"),
                ).forEach { (m, icon, label) ->
                    val on = camera == m
                    Box(
                        Modifier.size(50.dp).shadow(6.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                            .background(if (on) RuteaColors.night else R.surface).semantics { selected = on }
                            .clickable(role = Role.Button, onClickLabel = label) { camera = m; tick++ },
                        contentAlignment = Alignment.Center,
                    ) { Icon(icon, label, tint = if (on) RuteaColors.mint else R.ink) }
                }
            }
        }
        val closeButton = @Composable {
            Box(
                Modifier.size(50.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(R.surface)
                    .clickable(role = Role.Button, onClickLabel = if (embedded) "Lista de paradas" else "Cerrar mapa", onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { Icon(if (embedded) Icons.AutoMirrored.Filled.List else Icons.Filled.CloseFullscreen, null, tint = R.ink) }
        }

        if (landscape) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                if (d != null && route != null) {
                    SidePanel(route, d, closeButton, onNavigate = { model.navigate(context, d) }, onDone = { model.mark(d, ClientEvent.Kind.DELIVERY_COMPLETED) }, onFail = { onFail(d) })
                } else {
                    Box(Modifier.padding(16.dp)) { closeButton() }
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.padding(top = 12.dp, end = 12.dp)) { cameraButtons() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    closeButton()
                    if (d != null) {
                        Spacer(Modifier.size(10.dp))
                        Column(
                            Modifier.weight(1f).shadow(6.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(RuteaColors.night)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                listOfNotNull("SIGUIENTE", d.legDistanceM?.let { Fmt.distance(it).uppercase() }, d.etaAt?.let { Fmt.time(it) }).joinToString(" · "),
                                style = ts(12, FontWeight.Bold, RuteaColors.mint),
                            )
                            Text(d.line1, style = ts(16, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 24.dp, end = 16.dp), horizontalArrangement = Arrangement.End) { cameraButtons() }
                Spacer(Modifier.weight(1f))
                if (d != null && route != null) BottomSheet(route, d, onNavigate = { model.navigate(context, d) }, onDone = { model.mark(d, ClientEvent.Kind.DELIVERY_COMPLETED) }, onFail = { onFail(d) })
            }
        }
    }
}

private fun stopTitle(route: RouteDto, d: DeliveryDto): String {
    val index = route.ordered.indexOfFirst { it.id == d.id } + 1
    return "PARADA $index DE ${route.deliveries.size}" + if (d.priority == Priority.URGENT) " · URGENTE" else ""
}

/** Landscape (dashboard mount): the stop and the actions in a side panel, the map uses the rest. */
@Composable
private fun SidePanel(route: RouteDto, d: DeliveryDto, closeButton: @Composable () -> Unit, onNavigate: () -> Unit, onDone: () -> Unit, onFail: () -> Unit) {
    Column(
        Modifier.width(330.dp).fillMaxHeight().padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
            .shadow(12.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(R.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            closeButton()
            Spacer(Modifier.size(10.dp))
            Column {
                Text(stopTitle(route, d), style = ts(12, FontWeight.Bold, R.muted))
                Text(
                    listOfNotNull(d.legDistanceM?.let { Fmt.distance(it) }, d.etaAt?.let { "llegada ${Fmt.time(it)}" }).joinToString(" · "),
                    style = ts(13, FontWeight.Bold, R.softInk),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            d.recipientName?.let { Text(it, style = ts(20, FontWeight.Black, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(d.line1, style = ts(15, FontWeight.Medium, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(d.line2, style = ts(13, color = R.muted), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        PrimaryButton("Navegar", icon = Icons.Filled.Navigation, height = 48.dp, onClick = onNavigate)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Entregado", Modifier.weight(1f), color = R.success, foreground = R.onSuccess, height = 52.dp, onClick = onDone)
            DangerOutlineButton("No entregado", Modifier.weight(1f), height = 52.dp, onClick = onFail)
        }
    }
}

@Composable
private fun BottomSheet(route: RouteDto, d: DeliveryDto, onNavigate: () -> Unit, onDone: () -> Unit, onFail: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().shadow(12.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(R.surface)
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp, 5.dp).clip(CircleShape).background(R.line))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stopTitle(route, d), style = ts(12, FontWeight.Bold, R.muted))
                Text(d.recipientName ?: d.line1, style = ts(18, FontWeight.Black, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PrimaryButton("Navegar", Modifier.width(130.dp), height = 48.dp, onClick = onNavigate)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Entregado", Modifier.weight(1f), color = R.success, foreground = R.onSuccess, onClick = onDone)
            DangerOutlineButton("No entregado", Modifier.weight(1f), onClick = onFail)
        }
    }
}
