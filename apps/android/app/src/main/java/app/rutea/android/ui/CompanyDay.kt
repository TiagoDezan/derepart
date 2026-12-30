package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rutea.android.core.ApiError
import app.rutea.android.core.CompanyRouteChange
import app.rutea.android.core.Day
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.load
import app.rutea.android.core.loadProblems
import app.rutea.android.core.parcelsText
import app.rutea.android.core.sharedProof
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.Fmt
import app.rutea.android.core.GeocodeCandidate
import app.rutea.android.core.LatLng
import app.rutea.android.core.NewCompanyRoute
import app.rutea.android.core.PlaceKind
import app.rutea.android.core.RouteDto
import app.rutea.android.core.RouteStart
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.RouteSummaryDto
import app.rutea.android.core.SplitPiece
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.progress
import app.rutea.android.core.progressText
import app.rutea.android.core.stopsText
import app.rutea.android.core.summary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The routes of the company on one day, how each is going, and who has them. */
@Composable
fun CompanyDayPage(fleet: CompanyModel, onClose: () -> Unit) {
    var team by remember { mutableStateOf(false) }
    var map by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { fleet.loadMembers(); fleet.app.loadCompanies() }
    Polling(30, fleet.day) { fleet.loadRoutes() }

    val given = fleet.routes.filter { it.driver != null || it.status == RouteStatus.COMPLETED }
    val open = fleet.routes - given.toSet()
    val onRoad = fleet.routes.count { it.status == RouteStatus.IN_PROGRESS }
    CardPage(fleet.company.name, onClose, action = { CircleIconButton(Icons.Filled.Groups, "Equipo", tint = R.primary) { team = true } }, bottom = {
        if (fleet.company.canPlan) PrimaryButton("Nueva ruta", icon = Icons.Filled.Add) { creating = true }
    }) {
        CompanyPlanNotice(fleet.app, fleet.company)
        DayBar(fleet.day, fleet::choose)
        if (fleet.day == LocalDate.now() && onRoad > 0) RowCard {
            InfoRow(Icons.Filled.Map, "Ver en el mapa", if (onRoad == 1) "1 repartidor en ruta" else "$onRoad repartidores en ruta", onClick = { map = true }) { Chevron() }
        }
        if (given.isNotEmpty()) {
            SectionLabel("Rutas")
            RowCard { Rows(given) { r -> RouteRow(fleet, r) { opened = r.id } } }
        }
        if (open.isNotEmpty()) RowCard {
            Rows(open) { r -> InfoRow(Icons.Filled.Inventory2, r.name, stopsText(r.deliveriesTotal), onClick = { opened = r.id }) { RouteStatePill(r) } }
        }
        if (fleet.routes.isEmpty()) {
            if (fleet.loaded) Hero(Icons.Filled.Inventory2, "Sin rutas este día", if (fleet.company.canPlan) "Crea la primera y dásela a un repartidor." else "") else Loading()
        }
    }
    if (team) TeamPage(fleet) { team = false }
    if (map) LiveMapPage(fleet) { map = false }
    if (creating) CompanyRoutePage(fleet, null) { creating = false }
    opened?.let { CompanyRoutePage(fleet, it) { opened = null } }
}

@Composable
private fun Loading() = Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = R.primary) }

/** Yesterday, today, tomorrow, or any other. */
@Composable
private fun DayBar(day: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val near = listOf(today.minusDays(1), today, today.plusDays(1))
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.surface2).padding(4.dp)) {
        near.forEach { d -> Segment(d == day, Modifier.weight(1f), { onPick(d) }) { Text(Day.label(d), style = ts(14, FontWeight.SemiBold, R.ink), maxLines = 1) } }
        Segment(day !in near, Modifier.weight(1f), { picking = true }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.CalendarMonth, "Elegir día", tint = R.ink, modifier = Modifier.size(18.dp))
                if (day !in near) Text(Day.short(day), style = ts(14, FontWeight.SemiBold, R.ink), maxLines = 1)
            }
        }
    }
    if (picking) DayDialog(day, null, { picking = false }, onPick)
}

@Composable
internal fun Segment(on: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) = Box(
    modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).background(if (on) R.surface else Color.Transparent).semantics { selected = on }.clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
) { content() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayDialog(day: LocalDate, from: LocalDate?, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    fun date(utc: Long) = Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate()
    val state = rememberDatePickerState(day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), selectableDates = object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long) = from == null || date(utcTimeMillis) >= from
    })
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ state.selectedDateMillis?.let { onPick(date(it)) }; onDismiss() }) { Text("Vale") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    ) { DatePicker(state) }
}

@Composable
private fun RouteRow(fleet: CompanyModel, r: RouteSummaryDto, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(r.driver?.name ?: "–", fleet.color(r.driver?.id))
            TwoLines(r.driver?.name ?: r.name, if (r.driver != null) r.name else null, Modifier.weight(1f))
            RouteStatePill(r)
        }
        if (r.status != RouteStatus.PLANNED && r.status != RouteStatus.DRAFT) ProgressLine(r.progress, fleet.color(r.driver?.id))
        Text(r.progressText, style = ts(13, color = R.muted))
    }
}

private enum class Picking { DAY, TIME, START, ADDRESS, SCAN, SHEET, DRIVER }

/** A new route (`routeId` null), or one of the company's: day, start, stops and who does it. */
@Composable
fun CompanyRoutePage(fleet: CompanyModel, routeId: String?, onClose: () -> Unit) {
    val model = fleet.app
    val scope = rememberCoroutineScope()
    val isNew = routeId == null
    var name by remember { mutableStateOf("") }
    var day by remember { mutableStateOf(maxOf(fleet.day, LocalDate.now())) }
    var time by remember { mutableStateOf("08:30") }
    var start by remember { mutableStateOf<GeocodeCandidate?>(null) }
    var driver by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Picking?>(null) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DeliveryDto?>(null) }
    var proof by remember { mutableStateOf<DeliveryDto?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var splitting by remember { mutableStateOf<RouteDto?>(null) }

    DisposableEffect(Unit) { onDispose { model.companyDraft = null } }
    LaunchedEffect(Unit) {
        if (fleet.members.isEmpty()) fleet.loadMembers()
        if (routeId == null) {
            model.places.firstOrNull { it.kind == PlaceKind.WAREHOUSE }?.let { p -> start = p.candidate().copy(formattedAddress = "${p.label}, ${p.address}") }
        } else {
            val ok = fleet.perform {
                val r = model.backend.route(routeId)
                model.companyDraft = r
                name = r.name; driver = r.driver?.id
                day = Day.parse(r.scheduledOn) ?: day
                time = r.departTime ?: time
            }
            if (!ok) onClose()
        }
    }

    val route = model.companyDraft
    val editable = if (route == null) isNew else route.status == RouteStatus.DRAFT || route.status == RouteStatus.PLANNED
    val stops = route?.ordered.orEmpty()

    /** The stops go to the server one by one, so the route has to exist before the first. */
    fun add(what: Picking) {
        if (model.companyDraft != null) { picking = what; return }
        val from = start ?: run { picking = Picking.START; return }
        scope.launch {
            saving = true
            val ok = fleet.perform {
                model.companyDraft = model.backend.createCompanyRoute(
                    fleet.id, NewCompanyRoute(name.nilIfEmpty() ?: "Ruta del ${Day.short(day)}", RouteStart(from.formattedAddress, from.lat, from.lng), day.toString(), time),
                )
            }
            saving = false
            if (ok) picking = what
        }
    }

    /** Only what is different goes to the server. */
    suspend fun apply(chosen: String?) {
        var r = model.companyDraft ?: return
        name.nilIfEmpty()?.takeIf { it != r.name }?.let { r = model.backend.renameRoute(r.id, it) }
        val change = CompanyRouteChange(
            driver = if (chosen != r.driver?.id) CompanyRouteChange.Driver(chosen) else null,
            scheduledOn = day.toString().takeIf { it != r.scheduledOn }, departTime = time.takeIf { it != r.departTime },
        )
        if (!change.isEmpty) r = model.backend.updateCompanyRoute(fleet.id, r.id, change)
        model.companyDraft = r
    }

    fun save() {
        scope.launch {
            saving = true
            val ok = fleet.perform { apply(driver) }
            val r = model.companyDraft
            val planned = !ok || r == null || r.deliveries.isEmpty() || r.plan?.stale == false || model.optimize(r.optimizationMode, model.store.isPro)
            if (ok && planned) { fleet.loadRoutes(); onClose() }
            saving = false
        }
    }

    CardPage(if (isNew) "Nueva ruta" else route?.name.orEmpty(), { if (!saving) onClose() }, bottom = if (!editable) null else ({
        PrimaryButton("Guardar ruta", enabled = !isNew || stops.isNotEmpty(), loading = saving || model.busy, onClick = ::save)
    })) {
        if (!isNew && route == null) { Loading(); return@CardPage }
        if (route != null && !editable) RowCard {
            val s = route.summary
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(route.driver?.name ?: "–", fleet.color(route.driver?.id))
                    TwoLines(route.driver?.name ?: "Sin asignar", s.progressText, Modifier.weight(1f))
                    RouteStatePill(s)
                }
                ProgressLine(s.progress, fleet.color(route.driver?.id))
            }
        }
        RowCard {
            if (editable) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTile(Icons.Filled.Sell)
                    BasicTextField(
                        name, { name = it.take(80) }, Modifier.weight(1f).semantics { contentDescription = "Nombre de la ruta" }, singleLine = true,
                        textStyle = ts(15, FontWeight.Bold, R.ink), cursorBrush = SolidColor(R.primary), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        decorationBox = { field -> Box { if (name.isEmpty()) Text("Nombre de la ruta", style = ts(15, FontWeight.Bold, R.muted)); field() } },
                    )
                }
                RowLine()
            }
            fun open(p: Picking): (() -> Unit)? = if (editable) ({ picking = p }) else null
            InfoRow(Icons.Filled.CalendarMonth, "Día", Day.label(day), onClick = open(Picking.DAY)) { if (editable) Change() }
            RowLine()
            InfoRow(Icons.Filled.Schedule, "Hora de salida", time, onClick = open(Picking.TIME)) { if (editable) Change() }
            RowLine()
            InfoRow(Icons.Filled.MyLocation, "Salida", route?.start?.label?.nilIfEmpty() ?: start?.formattedAddress ?: "Elige de dónde sale", onClick = open(Picking.START)) { if (editable) Change() }
        }
        SectionLabel(if (stops.isEmpty()) "Paradas" else "Paradas · ${stops.size}")
        RowCard {
            if (editable) {
                Box {
                    InfoRow(Icons.Filled.Add, "Añadir paradas", "Escanear, escribir o Excel", enabled = !saving, onClick = { adding = true }) { Chevron() }
                    DropdownMenu(adding, { adding = false }) {
                        DropdownMenuItem({ Text("Escanear etiquetas") }, leadingIcon = { Icon(Icons.Filled.CenterFocusWeak, null) }, onClick = { adding = false; add(Picking.SCAN) })
                        DropdownMenuItem({ Text("Añadir dirección") }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = { adding = false; add(Picking.ADDRESS) })
                        DropdownMenuItem({ Text("Importar hoja de cálculo") }, leadingIcon = { Icon(Icons.Filled.TableChart, null) }, onClick = { adding = false; add(Picking.SHEET) })
                    }
                }
                if (stops.isNotEmpty()) RowLine()
            }
            // The order on screen: right after adding stops, only some of them have a place in the plan.
            Rows(stops) { d -> StopRow(d, stops.indexOf(d) + 1, editable, onEdit = { editing = d }, onProof = { proof = d }) { scope.launch { model.removeDelivery(d) } } }
        }
        if (editable) {
            SectionLabel("¿Quién la hace?")
            RowCard {
                val m = fleet.member(driver)
                val problems = m?.let { loadProblems(it, stops) }.orEmpty()
                if (m != null) InfoRow(fleet.nameOf(m), m.vehicle.name, { Avatar(m.name, fleet.color(m.userId)) }, onClick = { picking = Picking.DRIVER }) { Change() }
                else InfoRow(Icons.Filled.Person, "Un repartidor", "Elige a quién se la das", onClick = { picking = Picking.DRIVER }) { Chevron() }
                problems.forEach { WarningLine(it) }
                RowLine()
                InfoRow(Icons.AutoMirrored.Filled.CallSplit, "Dividir entre varios", "Rutea reparte las paradas por zonas", enabled = stops.size > 1 && !saving, onClick = {
                    scope.launch { saving = true; if (fleet.perform { apply(null) }) { driver = null; splitting = model.companyDraft }; saving = false }
                }) { Chevron() }
                RowLine()
                InfoRow(Icons.Filled.Schedule, "Decidir después", "Queda sin asignar", onClick = { driver = null }) { if (driver == null) Icon(Icons.Filled.Check, "Seleccionado", tint = R.primary) }
            }
        }
        if (!isNew && route != null && route.status != RouteStatus.IN_PROGRESS) RowCard { ActionRow("Eliminar ruta", R.danger) { deleting = true } }
    }

    when (picking) {
        Picking.DAY -> DayDialog(day, LocalDate.now(), { picking = null }) { day = it }
        Picking.TIME -> TimeDialog("Hora de salida", time, { picking = null }) { time = it }
        Picking.START -> StartPicker(model, { picking = null }) { c ->
            scope.launch {
                when {
                    model.companyDraft != null -> model.setStart(c)
                    c != null -> start = c
                    else -> model.location.current()?.let { start = GeocodeCandidate("Mi ubicación", lat = it.lat, lng = it.lng, score = 1.0) }
                        ?: run { model.error = "No encontramos tu ubicación. Revisa el permiso de ubicación." }
                }
            }
        }
        Picking.ADDRESS -> AddAddressSheet(model) { picking = null }
        Picking.SCAN -> Dialog({ picking = null }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { ScanScreen(model) { picking = null } }
        Picking.SHEET -> ImportSheetPage(model, fleet.id) { picking = null }
        Picking.DRIVER -> DriverPicker(fleet, driver, { picking = null }) { driver = it }
        null -> {}
    }
    editing?.let { StopDetails(model, it) { editing = null } }
    proof?.let { d -> d.sharedProof?.let { ProofPage(model, it, d.routeId) { proof = null } } }
    splitting?.let { r -> SplitRoutePage(fleet, r, onClose = { splitting = null }) { splitting = null; onClose() } }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("¿Eliminar esta ruta?") }, text = { Text("Se borran también sus paradas. No se pueden recuperar.") },
        confirmButton = {
            TextButton({
                deleting = false
                scope.launch { if (fleet.perform { model.backend.deleteRoute(routeId ?: return@perform) }) { fleet.loadRoutes(); onClose() } }
            }) { Text("Eliminar", color = R.danger) }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun StopRow(d: DeliveryDto, number: Int, editable: Boolean, onEdit: () -> Unit, onProof: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = if (editable) 4.dp else 14.dp, top = if (editable) 4.dp else 10.dp, bottom = if (editable) 4.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StopDot(number, d.status, d.priority)
        TwoLines(d.line1, listOfNotNull(d.recipientName, d.city, d.load.label, if (editable) null else d.failureReason?.label?.takeIf { d.status == DeliveryStatus.FAILED } ?: d.status.label).joinToString(" · "), Modifier.weight(1f))
        if (d.proof != null) IconButton(onProof) { Icon(Icons.Filled.Verified, "Ver comprobante", tint = R.primary) }
        if (editable) Box {
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Opciones de la parada", tint = R.muted) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Editar detalles") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onEdit() })
                DropdownMenuItem({ Text("Quitar parada", color = R.danger) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = R.danger) }, onClick = { menu = false; onRemove() })
            }
        }
    }
}

@Composable
private fun DriverPicker(fleet: CompanyModel, selected: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) = PickerSheet("¿Quién la hace?", onDismiss) {
    RowCard {
        Rows(fleet.people) { m ->
            InfoRow(fleet.nameOf(m), m.vehicle.name, { Avatar(m.name, fleet.color(m.userId)) }, onClick = { onDismiss(); onPick(m.userId) }) {
                if (m.userId == selected) Icon(Icons.Filled.Check, "Seleccionado", tint = R.primary)
            }
        }
    }
    if (fleet.drivers.isEmpty()) Box(Modifier.padding(top = 10.dp)) { Footnote("Todavía no hay repartidores. Invítalos desde Equipo.") }
}

/** Choose the drivers, see who would get what, and only then share the stops. */
@Composable
private fun SplitRoutePage(fleet: CompanyModel, route: RouteDto, onClose: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(emptyList<String>()) }
    var pieces by remember { mutableStateOf(emptyList<SplitPiece>()) }
    var working by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(chosen) {
        if (chosen.size < 2) { pieces = emptyList(); working = false; return@LaunchedEffect }
        working = true
        delay(500)  // one more driver may be tapped right after
        var fresh = emptyList<SplitPiece>()
        fleet.quietly { fresh = fleet.backend.previewSplit(fleet.id, route.id, chosen) }
        pieces = fresh
        working = false
    }

    CardPage("Dividir ${route.deliveries.size} paradas", { if (!saving) onClose() }, bottom = {
        PrimaryButton("Repartir rutas", icon = Icons.AutoMirrored.Filled.CallSplit, enabled = pieces.isNotEmpty() && !working, loading = saving) {
            scope.launch {
                saving = true
                if (fleet.perform { fleet.backend.split(fleet.id, route.id, pieces) }) { fleet.loadRoutes(); onDone() }
                saving = false
            }
        }
    }) {
        SectionLabel("Repartidores")
        RowCard {
            Rows(fleet.people) { m ->
                val on = m.userId in chosen
                InfoRow(fleet.nameOf(m), m.vehicle.type.label, { Avatar(m.name, fleet.color(m.userId)) }, onClick = { if (!saving) chosen = if (on) chosen - m.userId else chosen + m.userId }) {
                    Icon(if (on) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, if (on) "Elegido" else null, tint = if (on) R.primary else R.muted)
                }
            }
        }
        Footnote("Cada uno recibe una zona, con jornadas de duración parecida.")
        if (chosen.size > 1) {
            SectionLabel("Así queda")
            RowCard {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                    val at = route.deliveries.associate { it.id to it.position }
                    val from = route.start.position
                    FleetMap(
                        lines = pieces.map { p -> MapLine(listOfNotNull(from) + p.deliveryIds.mapNotNull { at[it] }, fleet.color(p.driverId)) },
                        dots = pieces.flatMap { p -> p.deliveryIds.mapNotNull { at[it] }.map { MapDot(it, fleet.color(p.driverId)) } } + listOfNotNull(from).map { MapDot(it, RuteaColors.night, big = true) },
                        modifier = Modifier.fillMaxSize(), interactive = false, dashed = false, area = listOfNotNull(from) + at.values.filterNotNull(),
                    )
                    if (working) Box(Modifier.clip(CircleShape).background(R.surface).padding(12.dp)) { CircularProgressIndicator(Modifier.size(24.dp), color = R.primary) }
                }
                pieces.forEach { p ->
                    RowLine()
                    val who = fleet.member(p.driverId)?.name.orEmpty()
                    InfoRow(stopsText(p.deliveryIds.size), listOfNotNull(Fmt.duration(p.durationS), Fmt.distance(p.distanceM), p.parcels?.let(::parcelsText)).joinToString(" · "), { Avatar(who, fleet.color(p.driverId)) }) { Text(who, style = ts(14, FontWeight.SemiBold, R.muted)) }
                    loadProblems(who, p.parcels ?: 0, fleet.member(p.driverId)?.vehicle?.capacity?.takeIf { p.overCapacity }, p.missingSkills).forEach { WarningLine(it) }
                }
            }
        }
    }
}
