package app.rutea.android.ui

import android.app.Activity
import android.util.Log
import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.rutea.android.core.AppModel
import app.rutea.android.core.ClientEvent
import app.rutea.android.core.CustomerMessage
import app.rutea.android.core.DaySummary
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.FailureReason
import app.rutea.android.core.Fmt
import app.rutea.android.core.Guidance
import app.rutea.android.core.ManeuverIcon
import app.rutea.android.core.NavApp
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.Priority
import app.rutea.android.core.RouteDto
import app.rutea.android.core.RouteExport
import app.rutea.android.core.window
import app.rutea.android.core.RoutePresence
import app.rutea.android.core.placeKey
import app.rutea.android.core.StopLoad
import app.rutea.android.core.companyOf
import app.rutea.android.core.door
import app.rutea.android.core.load
import app.rutea.android.core.proves
import app.rutea.android.core.trackingLink
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Inventory2
import kotlinx.coroutines.async
import com.google.android.play.core.review.ReviewManagerFactory
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Driving mode: one stop at a time, big buttons, map preview that opens the full-screen GPS map. */
@Composable
fun DeliveryModeScreen(model: AppModel, onBack: () -> Unit) {
    val route = model.route ?: return
    val context = LocalContext.current
    var fullMap by remember { mutableStateOf(false) }
    var failing by remember { mutableStateOf<DeliveryDto?>(null) }
    var proving by remember { mutableStateOf<DeliveryDto?>(null) }
    var summary by remember { mutableStateOf(false) }
    var confirmFinish by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Location for the GPS and the arrival notice; notifications for the notice and the route on the lock screen.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val missing = buildList {
            if (!model.location.fine) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            if (Build.VERSION.SDK_INT >= 33 && !RoutePresence.canNotify(context)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) ask.launch(missing.toTypedArray())
    }
    // Back from the permission dialogs or from Settings.
    LifecycleResumeEffect(Unit) { RoutePresence.update(context.applicationContext, model); onPauseOrDispose {} }
    LaunchedEffect(model.openGps) { if (model.openGps) { model.openGps = false; if (!landscape) fullMap = true } }
    LaunchedEffect(model.failingStop, route.id) {
        val id = model.failingStop ?: return@LaunchedEffect
        failing = route.deliveries.firstOrNull { it.id == id && it.status.isOpen }
        model.failingStop = null
    }

    fun deliver(d: DeliveryDto) { if (model.asksProof) proving = d else model.mark(d, ClientEvent.Kind.DELIVERY_COMPLETED) }

    val d = route.current
    when {
        // Landscape: the GPS map with the stop in a side panel. One call for both, so that turning the phone doesn't restart the GPS.
        d != null && (landscape || fullMap) -> {
            BackHandler(fullMap) { fullMap = false }
            FullMapScreen(model, embedded = !fullMap, onClose = { if (fullMap) fullMap = false else onBack() }, onDone = ::deliver, onFail = { failing = it })
        }
        d != null -> StopCard(model, route, d, onBack, onMap = { fullMap = true }, onDone = ::deliver, onProof = { stop -> if (model.proves(route.company)) proving = stop else model.paywall = PaywallReason.PROOF }, onFail = { failing = it }, onFinish = { confirmFinish = true },
            onSummary = { summary = true }, onRecalc = { scope.launch { model.optimize(route.optimizationMode, model.store.isPro, fromHere = true) } })
        else -> {
            LaunchedEffect(route.id) {
                if (!model.routeFinished(route)) return@LaunchedEffect
                delay(1_500)
                if (summary) return@LaunchedEffect
                model.reviewAsked()
                // Google Play decides whether its dialog is shown, and doesn't say.
                runCatching {
                    val reviews = ReviewManagerFactory.create(context)
                    reviews.launchReviewFlow(context as Activity, reviews.requestReviewFlow().await()).await()
                }.onFailure { Log.w("Rutea", "Review dialog not available", it) }
            }
            Finished(route, onSummary = { summary = true }) { scope.launch { model.complete(); onBack() } }
        }
    }

    proving?.let { ProofCapture(model, it, model.companyOf(it)) { proving = null } }
    if (summary) DaySummaryPage(model, DaySummary.dayOf(route.startedAt ?: route.createdAt) ?: LocalDate.now()) { summary = false }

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
    onDone: (DeliveryDto) -> Unit, onProof: (DeliveryDto) -> Unit, onFail: (DeliveryDto) -> Unit, onFinish: () -> Unit, onSummary: () -> Unit, onRecalc: () -> Unit,
) {
    val context = LocalContext.current
    val done = route.deliveries.count { !it.status.isOpen }
    val index = route.ordered.indexOfFirst { it.id == d.id } + 1
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }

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
                    DropdownMenuItem({ Text("Detalles de la parada") }, { menu = false; details = true }, leadingIcon = { Icon(Icons.Filled.Edit, null) })
                    DropdownMenuItem({ Text("Paradas y comprobantes") }, { menu = false; onSummary() }, leadingIcon = { Icon(Icons.Filled.Verified, null) })
                    DropdownMenuItem({ Text("Terminar ruta", color = R.danger) }, { menu = false; onFinish() }, leadingIcon = { Icon(Icons.Filled.Flag, null, tint = R.danger) })
                }
            }
        }

        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(22.dp))) {
            RouteMap(route, Modifier.fillMaxSize(), highlight = d.id, interactive = false)
            Box(Modifier.matchParentSize().clickable(onClickLabel = "Abrir GPS", onClick = onMap))
            Row(
                Modifier.align(Alignment.BottomEnd).padding(12.dp).clip(CircleShape).background(RuteaColors.night).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Navigation, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Abrir GPS", style = ts(14, FontWeight.Bold, Color.White))
            }
        }

        Card(padding = 18.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (d.priority != Priority.NORMAL || d.window.label != null) {
                        Pill(listOfNotNull(d.priority.takeIf { it != Priority.NORMAL }?.label, d.window.label).joinToString(" · "), R.warnBg, R.warnInk)
                    }
                    Spacer(Modifier.weight(1f))
                    if (d.etaAt != null) Text("llegada ≈ ${Fmt.time(d.etaAt)}", style = ts(14, FontWeight.SemiBold, R.muted))
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    d.recipientName?.let { Text(it, style = ts(26, FontWeight.Black, R.ink)) }
                    Text(d.line1, style = ts(18, FontWeight.Medium, R.ink))
                    Text(d.line2, style = ts(16, color = R.muted))
                    d.notes?.let { Text(it, style = ts(14, color = R.muted), modifier = Modifier.padding(top = 4.dp)) }
                    LoadChips(d.load)
                    PlaceMemoryCard(model, d)
                }
                PrimaryButton(d.legDistanceM?.let { "Navegar · ${Fmt.distance(it)}" } ?: "Navegar", icon = Icons.Filled.Navigation) { model.navigate(context, d) }
                if (route.openCount > 1) {
                    val stops = RouteExport.block(route, RouteExport.hasGoogleMaps(context)).size
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                            if (!RouteExport.open(context, route, model.currentVehicle)) model.error = "No hay ninguna app de mapas para abrir la ruta."
                        },
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = R.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Abrir $stops paradas en Google Maps", style = ts(15, FontWeight.SemiBold, R.primary))
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigAction("Entregado", Icons.Filled.Check, R.success, R.onSuccess, null, Modifier.weight(1f)) { onDone(d) }
            BigAction("No entregado", Icons.Filled.Close, R.dangerSoft, R.danger, R.danger, Modifier.weight(1f)) { onFail(d) }
        }
        if (!model.asksProof) SecondaryButton("Entregar con foto o firma", Modifier.fillMaxWidth(), height = 48.dp, icon = Icons.Filled.PhotoCamera) { onProof(d) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            d.phone?.let { phone ->
                SecondaryButton("Llamar", Modifier.weight(1f)) { model.call(context, phone) }
                MessageButton(model, d, phone, Modifier.weight(1f))
            }
            SecondaryButton("Saltar", Modifier.weight(1f)) { model.mark(d, ClientEvent.Kind.DELIVERY_SKIPPED) }
        }
        if (route.openCount > 1) SecondaryButton("Ir a otra parada", Modifier.fillMaxWidth(), height = 48.dp, icon = Icons.Filled.SwapVert) { choosing = true }
        if (model.pendingEvents.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CloudUpload, null, tint = R.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("${model.pendingEvents.size} cambios pendientes de enviar", style = ts(13, color = R.muted))
            }
        }
    }
    if (details) StopDetails(model, d) { details = false }
    if (choosing) {
        val footer = if (model.store.isPro && !model.isFree) "Las demás paradas se reordenan a partir de la que elijas." else "Las demás paradas siguen en el mismo orden."
        StopPicker(model, "Ir a otra parada", footer, hidden = d.id, onDismiss = { choosing = false }) { it?.let(model::goNext) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoadChips(load: StopLoad) {
    val chips = listOfNotNull(load.label?.let { it to Icons.Filled.Inventory2 }) + load.skills.map { it to Icons.Filled.Build }
    if (chips.isEmpty()) return
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.forEach { (text, icon) ->
            Row(Modifier.clip(CircleShape).background(R.soft).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(icon, null, tint = R.softInk, modifier = Modifier.size(15.dp))
                Text(text, style = ts(14, FontWeight.Bold, R.softInk))
            }
        }
    }
}

/** What the driver, or the team, wrote down the last time they were at this address. */
@Composable
private fun PlaceMemoryCard(model: AppModel, d: DeliveryDto) {
    val door = model.door(d)
    val visits = model.records.place(d.placeKey)?.visits ?: 0
    door.note?.let { note ->
        Row(
            Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(R.soft).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.MeetingRoom, null, tint = R.softInk, modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text(note, style = ts(16, FontWeight.SemiBold, R.ink))
        }
    }
    door.by?.let { Text("Guardado por $it", style = ts(13, color = R.muted), modifier = Modifier.padding(top = 2.dp)) }
    if (visits > 0) Text("Entregas anteriores aquí: $visits", style = ts(13, color = R.muted), modifier = Modifier.padding(top = 2.dp))
}

/** Opens WhatsApp or Messages with the text written; the driver checks it and sends it. */
@Composable
private fun MessageButton(model: AppModel, d: DeliveryDto, phone: String, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    fun write(intent: (String) -> Intent?) {
        menu = false
        scope.launch {
            writing = true
            val link = async { model.trackingLink(d) }
            val text = CustomerMessage.text(model.customerMoment(d), d.streetLine, d.country, link = link.await())
            writing = false
            val ok = intent(text)?.let { runCatching { context.startActivity(it) }.isSuccess } ?: false
            if (!ok) model.error = "No se ha podido abrir la app de mensajes."
        }
    }
    Box(modifier) {
        SecondaryButton(if (writing) "Un momento…" else "Avisar", Modifier.fillMaxWidth()) { if (!writing) menu = true }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("WhatsApp") }, { write { CustomerMessage.whatsApp(phone, d.country, it) } }, enabled = CustomerMessage.international(phone, d.country) != null)
            DropdownMenuItem({ Text("SMS") }, { write { CustomerMessage.sms(phone, d.country, it) } })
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
private fun Finished(route: RouteDto, onSummary: () -> Unit, onClose: () -> Unit) {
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
        SecondaryButton("Resumen del día", Modifier.fillMaxWidth(), height = 52.dp, icon = Icons.Filled.Description, onClick = onSummary)
        PrimaryButton("Cerrar la ruta", onClick = onClose)
    }
}

/**
 * Rutea's GPS: follows the driver (heading up) with the next maneuver, the voice and the delivery buttons
 * always at hand. In landscape the stop goes to a side panel; `embedded` means it replaces the stop card
 * (the close button goes back to the list).
 */
@Composable
fun FullMapScreen(model: AppModel, embedded: Boolean, onClose: () -> Unit, onDone: (DeliveryDto) -> Unit, onFail: (DeliveryDto) -> Unit) {
    val route = model.route ?: return
    val d = route.current ?: return
    val guide = model.guidance
    /** null once the driver moves the map by hand. */
    var camera by remember { mutableStateOf<MapCamera?>(MapCamera.FOLLOW) }
    var tick by remember { mutableIntStateOf(0) }
    var located by remember { mutableStateOf(model.location.fine) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val context = LocalContext.current
    val view = LocalView.current
    fun here() = model.location.last.value?.takeIf { System.currentTimeMillis() - it.time < 15_000 }

    DisposableEffect(located) {
        val listener: (android.location.Location) -> Unit = guide::moved
        model.location.addListener(listener)
        onDispose { model.location.removeListener(listener) }
    }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false; guide.end(); RoutePresence.update(context.applicationContext, model) }
    }
    LaunchedEffect(d.id) { guide.guide(d, here()); RoutePresence.update(context.applicationContext, model) }
    // Back from another maps app, from the permission dialog or from Settings.
    LifecycleResumeEffect(d.id) { located = model.location.fine; guide.guide(d, here()); onPauseOrDispose {} }

    Box(Modifier.fillMaxSize().background(R.background)) {
        RouteMap(
            route, Modifier.fillMaxSize(), highlight = d.id, camera = camera ?: MapCamera.OVERVIEW, cameraTick = tick, showUser = true,
            guide = guide.path?.points.orEmpty(), onMoved = { camera = null },
        )

        val cameraButtons = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple(MapCamera.FOLLOW, Icons.Filled.MyLocation, "Seguir mi posición"),
                    Triple(MapCamera.OVERVIEW, Icons.Filled.Map, "Ver toda la ruta"),
                    Triple(MapCamera.NORTH, Icons.Filled.Explore, "Norte arriba"),
                ).forEach { (m, icon, label) -> MapButton(icon, label, camera == m) { camera = m; tick++ } }
                MapButton(
                    if (guide.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    if (guide.muted) "Activar la voz" else "Silenciar la voz", false,
                ) { guide.toggleMute() }
            }
        }
        val closeButton = @Composable {
            Box(
                Modifier.size(50.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(R.surface)
                    .clickable(role = Role.Button, onClickLabel = if (embedded) "Lista de paradas" else "Cerrar mapa", onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { Icon(if (embedded) Icons.AutoMirrored.Filled.List else Icons.Filled.CloseFullscreen, if (embedded) "Lista de paradas" else "Cerrar mapa", tint = R.ink) }
        }
        val banner = @Composable { m: Modifier -> Banner(guide, d, located, m, onRetry = { guide.retry(here()) }, onAllow = { openAppSettings(context) }) }

        if (landscape) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                SidePanel(model, route, d, closeButton, onDone = { onDone(d) }, onFail = { onFail(d) })
                Box(Modifier.weight(1f).padding(start = 10.dp, top = 12.dp, end = 10.dp)) { banner(Modifier.fillMaxWidth()) }
                Box(Modifier.padding(top = 12.dp, end = 12.dp)) { cameraButtons() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    closeButton()
                    banner(Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth().padding(top = 24.dp, end = 16.dp), horizontalArrangement = Arrangement.End) { cameraButtons() }
                Spacer(Modifier.weight(1f))
                BottomSheet(model, route, d, onDone = { onDone(d) }, onFail = { onFail(d) })
            }
        }
    }
}

@Composable
private fun MapButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.size(50.dp).shadow(6.dp, shape).clip(shape).background(if (on) RuteaColors.night else R.surface).semantics { selected = on }
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (on) RuteaColors.mint else R.ink) }
}

/** The next maneuver, big enough to read at a glance. */
@Composable
private fun Banner(guide: Guidance, d: DeliveryDto, located: Boolean, modifier: Modifier, onRetry: () -> Unit, onAllow: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val title = @Composable { small: String, m: Modifier ->
        Column(m) {
            Text(small, style = ts(12, FontWeight.Bold, RuteaColors.mint))
            Text(d.line1, style = ts(16, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Row(
        modifier.heightIn(min = 50.dp).shadow(6.dp, shape).clip(shape).background(RuteaColors.night).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val m = guide.maneuver
        when {
            guide.state == Guidance.State.GUIDING && m != null -> {
                Icon(icon(m.icon), null, tint = RuteaColors.mint, modifier = Modifier.size(40.dp))
                Column {
                    Text(Fmt.roughDistance(guide.distanceToManeuver), style = ts(22, FontWeight.Black, RuteaColors.mint))
                    Text(m.text, style = ts(15, FontWeight.SemiBold, Color.White), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            guide.state == Guidance.State.GUIDING -> title("SIGUIENTE", Modifier)
            guide.state == Guidance.State.ARRIVED -> {
                Icon(Icons.Filled.SportsScore, null, tint = RuteaColors.mint, modifier = Modifier.size(34.dp))
                title("HAS LLEGADO", Modifier)
            }
            guide.state == Guidance.State.FAILED -> {
                title("SIN INDICACIONES", Modifier.weight(1f))
                BannerAction("Reintentar", onRetry)
            }
            !located -> {
                title("SIN UBICACIÓN", Modifier.weight(1f))
                BannerAction("Permitir", onAllow)
            }
            else -> {
                CircularProgressIndicator(Modifier.size(26.dp), color = RuteaColors.mint, strokeWidth = 3.dp)
                title("CALCULANDO RUTA", Modifier)
            }
        }
    }
}

@Composable
private fun BannerAction(text: String, onClick: () -> Unit) =
    Text(text, style = ts(14, FontWeight.Bold, RuteaColors.mint), modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(10.dp))

private fun icon(m: ManeuverIcon) = when (m) {
    ManeuverIcon.STRAIGHT -> Icons.Filled.Straight
    ManeuverIcon.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
    ManeuverIcon.LEFT -> Icons.Filled.TurnLeft
    ManeuverIcon.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
    ManeuverIcon.RIGHT -> Icons.Filled.TurnRight
    ManeuverIcon.U_TURN -> Icons.Filled.UTurnLeft
    ManeuverIcon.ROUNDABOUT -> Icons.Filled.RoundaboutRight
    ManeuverIcon.ARRIVE -> Icons.Filled.SportsScore
}

private fun stopTitle(route: RouteDto, d: DeliveryDto): String {
    val index = route.ordered.indexOfFirst { it.id == d.id } + 1
    return "PARADA $index DE ${route.deliveries.size}" + if (d.priority == Priority.URGENT) " · URGENTE" else ""
}

/** "12 min · 4,5 km · llegada 18:05": live while guiding, from the plan otherwise. */
private fun progressLine(guide: Guidance, d: DeliveryDto): String =
    if (guide.state == Guidance.State.GUIDING) {
        listOf(Fmt.duration(maxOf(60.0, guide.remainingTime)), Fmt.roughDistance(guide.remainingDistance), "llegada ${Fmt.time(guide.eta.toString())}").joinToString(" · ")
    } else {
        listOfNotNull(d.legDistanceM?.let { Fmt.distance(it) }, d.etaAt?.let { "llegada ${Fmt.time(it)}" }).joinToString(" · ")
    }

/** Landscape (dashboard mount): the stop and the actions in a side panel, the map uses the rest. */
@Composable
private fun SidePanel(model: AppModel, route: RouteDto, d: DeliveryDto, closeButton: @Composable () -> Unit, onDone: () -> Unit, onFail: () -> Unit) {
    val context = LocalContext.current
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
                Text(progressLine(model.guidance, d), style = ts(13, FontWeight.Bold, R.softInk))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            d.recipientName?.let { Text(it, style = ts(20, FontWeight.Black, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(d.line1, style = ts(15, FontWeight.Medium, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(d.line2, style = ts(13, color = R.muted), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (model.navApp != NavApp.RUTEA) SecondaryButton("Abrir en ${model.navApp.label}", Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Filled.OpenInNew) { model.navigate(context, d) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Entregado", Modifier.weight(1f), color = R.success, foreground = R.onSuccess, height = 52.dp, onClick = onDone)
            DangerOutlineButton("No entregado", Modifier.weight(1f), height = 52.dp, onClick = onFail)
        }
    }
}

@Composable
private fun BottomSheet(model: AppModel, route: RouteDto, d: DeliveryDto, onDone: () -> Unit, onFail: () -> Unit) {
    val context = LocalContext.current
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
                Text(progressLine(model.guidance, d), style = ts(14, FontWeight.Bold, R.softInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (model.navApp != NavApp.RUTEA) SecondaryButton(model.navApp.label, height = 48.dp, icon = Icons.AutoMirrored.Filled.OpenInNew) { model.navigate(context, d) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Entregado", Modifier.weight(1f), color = R.success, foreground = R.onSuccess, onClick = onDone)
            DangerOutlineButton("No entregado", Modifier.weight(1f), onClick = onFail)
        }
    }
}
