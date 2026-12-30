package app.rutea.android.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AddressFields
import app.rutea.android.core.ApiError
import app.rutea.android.core.AppModel
import app.rutea.android.core.CompanyMemberDto
import app.rutea.android.core.Day
import app.rutea.android.core.DriverReportDto
import app.rutea.android.core.Fmt
import app.rutea.android.core.GeocodeResponse
import app.rutea.android.core.ImportRowDto
import app.rutea.android.core.RecognitionResult
import app.rutea.android.core.Skill
import app.rutea.android.core.StopLoad
import app.rutea.android.core.needsNetwork
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.parcelsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

// region Parcels and skills

/** Chips that can be on or off, in as many lines as they need. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkillChips(all: List<String>, chosen: List<String>, onChange: (List<String>) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { s ->
            val on = Skill.has(chosen, s)
            val color = if (on) R.onPrimary else R.ink
            Row(
                Modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (on) R.primary else R.surface2).semantics { selected = on }
                    .clickable(role = Role.Checkbox) { onChange(if (on) chosen.filter { Skill.key(it) != Skill.key(s) } else chosen + s) }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (on) Icon(Icons.Filled.Check, null, tint = color, modifier = Modifier.size(16.dp))
                Text(s, style = ts(14, FontWeight.SemiBold, color))
            }
        }
    }
}

/** How many parcels, and what the driver must be able to do. Only on the routes of a company. */
@Composable
fun StopLoadFields(model: AppModel, load: StopLoad, onChange: (StopLoad) -> Unit) {
    val known = Skill.union(listOf(model.teamSkills, load.skills))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(parcelsText(load.parcels), style = ts(16, FontWeight.SemiBold, R.ink), modifier = Modifier.weight(1f))
            Row(Modifier.clip(CircleShape).background(R.surface2)) {
                IconButton({ onChange(load.copy(parcels = load.parcels - 1)) }, enabled = load.parcels > 1) { Icon(Icons.Filled.Remove, "Un bulto menos", tint = if (load.parcels > 1) R.ink else R.muted) }
                IconButton({ onChange(load.copy(parcels = load.parcels + 1)) }, enabled = load.parcels < 999) { Icon(Icons.Filled.Add, "Un bulto más", tint = R.ink) }
            }
        }
        if (known.isNotEmpty()) {
            Text("El repartidor necesita", style = ts(13, FontWeight.Bold, R.muted))
            SkillChips(known, load.skills) { onChange(load.copy(skills = it)) }
        }
    }
}

/** What one person of the company can do. The list is the one the team uses: there is nothing else to set up. */
@Composable
fun MemberSkillsPage(fleet: CompanyModel, m: CompanyMemberDto, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(m.skills) }
    var added by remember { mutableStateOf(emptyList<String>()) }
    var new by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val all = Skill.union(listOf(fleet.app.teamSkills, added, m.skills))

    fun add() {
        val s = new.nilIfEmpty() ?: return
        if (chosen.size >= 10) return
        if (!Skill.has(all, s)) added = added + s
        if (!Skill.has(chosen, s)) chosen = chosen + (all.firstOrNull { Skill.key(it) == Skill.key(s) } ?: s)
        new = ""
    }

    CardPage("Competencias", onClose, bottom = {
        PrimaryButton("Guardar", loading = saving) {
            add()
            scope.launch {
                saving = true
                if (fleet.perform { fleet.backend.setSkills(fleet.id, m.userId, chosen.take(10)) }) { fleet.loadMembers(); onClose() }
                saving = false
            }
        }
    }) {
        if (all.isNotEmpty()) RowCard { Box(Modifier.padding(14.dp)) { SkillChips(all, chosen) { chosen = it } } }
        RowCard {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    new, { new = it.take(30) }, Modifier.weight(1f).semantics { contentDescription = "Añadir otra" }, singleLine = true, textStyle = ts(16, color = R.ink), cursorBrush = SolidColor(R.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { add() },
                    decorationBox = { field -> Box { if (new.isEmpty()) Text("Añadir otra: frío, grúa…", style = ts(16, color = R.muted)); field() } },
                )
                TextButton(::add, enabled = new.isNotBlank()) { Text("Añadir", style = ts(15, FontWeight.Bold, if (new.isNotBlank()) R.primary else R.muted)) }
            }
        }
        Footnote("Lo que ${m.name} sabe o puede hacer. En cada parada eliges lo que hace falta, y Rutea se la da a quien puede.")
    }
}

@Composable
fun WarningLine(text: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.Filled.WarningAmber, null, tint = R.warnInk, modifier = Modifier.size(20.dp))
    Text(text, style = ts(14, FontWeight.SemiBold, R.warnInk))
}

// endregion
// region Spreadsheet

private sealed interface SheetState {
    data object Waiting : SheetState
    data object Reading : SheetState
    data class Added(val address: String) : SheetState
    data class Duplicate(val address: String) : SheetState
    data class Review(val result: RecognitionResult) : SheetState
}

private data class SheetItem(val row: ImportRowDto, val state: SheetState = SheetState.Waiting)

private val sheetTypes = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/*", "application/csv", "application/vnd.ms-excel",
    "application/octet-stream",  // what some file apps say of anything
)

/** The stops of an Excel or CSV file. Clear addresses are added at once, the rest wait for a check. */
@Composable
fun ImportSheetPage(model: AppModel, company: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<SheetItem>() }
    var reading by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf<Int?>(null) }
    var stopsBefore by remember { mutableIntStateOf(0) }
    fun put(i: Int, s: SheetState) { items[i] = items[i].copy(state = s) }

    /** The server looks up a limited number a minute: a long list waits its turn. */
    suspend fun geocode(a: AddressFields): GeocodeResponse {
        repeat(6) {
            try { return model.backend.geocode(a) } catch (e: ApiError) { if (e.code != "RATE_LIMITED") throw e }
            delay(12_000)
        }
        throw ApiError("RATE_LIMITED")
    }

    /** Stops at the first problem that isn't of the address itself; "Continuar" goes on from there. */
    suspend fun process() {
        for (i in items.indices) {
            if (items[i].state != SheetState.Waiting) continue
            put(i, SheetState.Reading)
            val row = items[i].row
            val found = try { if (row.street == null) null else geocode(row.address) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                put(i, SheetState.Waiting)
                model.error = e.needsNetwork
                return
            }
            val d = row.delivery(found)
            if (d == null) { put(i, SheetState.Review(row.recognition(found))); continue }
            // Two people in the same building are two stops.
            val known = model.work?.deliveries.orEmpty().any { it.formattedAddress == d.formattedAddress && it.recipientName == d.recipientName && it.complement == d.complement && it.status.isOpen }
            if (known) { put(i, SheetState.Duplicate(d.formattedAddress)); continue }
            if (!model.addDelivery(d, model.store.isPro)) { put(i, SheetState.Waiting); return }
            put(i, SheetState.Added(d.formattedAddress))
        }
        model.vibrate(40)
    }

    fun run() {
        if (running) return
        running = true
        scope.launch { try { process() } finally { running = false } }
    }

    fun read(uri: Uri) {
        scope.launch {
            reading = true
            try {
                // One byte more than the limit is enough to know that it is too big.
                val data = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { s ->
                            val out = java.io.ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
                            while (out.size() <= MAX_SHEET) { val n = s.read(part); if (n < 0) break; out.write(part, 0, n) }
                            out.toByteArray()
                        }
                    }.getOrNull()
                }
                if (data == null || data.isEmpty()) throw ApiError("IMPORT_UNREADABLE")
                if (data.size > MAX_SHEET) throw ApiError("IMPORT_TOO_LONG")
                val rows = model.backend.readSheet(company, data)
                items.clear()
                items += rows.map { SheetItem(it) }
                run()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { model.error = e.needsNetwork } finally { reading = false }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::read) }

    CardPage("Importar hoja de cálculo", onClose) {
        Text("Elige un archivo de Excel (.xlsx) o CSV con una entrega en cada fila. La primera fila son los títulos: Dirección es obligatorio.", style = ts(15, color = R.muted))
        Text("También entiende: Nombre, Teléfono, Código postal, Ciudad, Notas, Desde, Hasta, Bultos y Competencias.", style = ts(15, color = R.muted))
        if (items.isEmpty()) {
            PrimaryButton("Elegir archivo", icon = Icons.Filled.TableChart, loading = reading) { runCatching { pick.launch(sheetTypes) }.onFailure { model.error = "No se ha podido abrir el selector de archivos." } }
            return@CardPage
        }
        val waiting = items.count { it.state == SheetState.Waiting }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (running) "Buscando ${items.size - waiting} de ${items.size}…" else "Paradas añadidas: ${items.count { it.state is SheetState.Added }}",
                style = ts(15, FontWeight.Bold, R.ink), modifier = Modifier.weight(1f),
            )
            if (running) CircularProgressIndicator(Modifier.size(20.dp), color = R.primary, strokeWidth = 2.dp)
        }
        if (!running && waiting > 0) SecondaryButton("Continuar", Modifier.fillMaxWidth(), height = 48.dp, icon = Icons.Filled.Refresh) { run() }
        RowCard {
            Rows(items.indices.toList()) { i ->
                val item = items[i]
                SheetRow(item, if (item.state is SheetState.Review && !running) ({ stopsBefore = model.work?.deliveries?.size ?: 0; reviewing = i }) else null)
            }
        }
    }
    reviewing?.let { i ->
        val item = items[i]
        (item.state as? SheetState.Review)?.let { s ->
            ConfirmAddressSheet(model, s.result, item.row.text, item.row.window, item.row.load) {
                reviewing = null
                val stops = model.work?.deliveries.orEmpty()
                if (stops.size > stopsBefore) put(i, SheetState.Added(stops.last().formattedAddress))
            }
        }
    }
}

private const val MAX_SHEET = 2_000_000

@Composable
private fun SheetRow(item: SheetItem, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("${item.row.line}", style = ts(13, FontWeight.Bold, R.muted), textAlign = TextAlign.Center, modifier = Modifier.width(30.dp))
        Column(Modifier.weight(1f)) {
            @Composable fun line(text: String, color: Color = R.ink) = Text(text, style = ts(15, FontWeight.SemiBold, color), maxLines = 2, overflow = TextOverflow.Ellipsis)
            when (val s = item.state) {
                SheetState.Waiting, SheetState.Reading -> line(item.row.text, R.muted)
                is SheetState.Added -> line(s.address)
                is SheetState.Duplicate -> { line(s.address); Text("Ya estaba en la ruta", style = ts(13, color = R.muted)) }
                is SheetState.Review -> { line(item.row.text); Text("Toca para revisar", style = ts(13, FontWeight.SemiBold, R.warnInk)) }
            }
        }
        when (item.state) {
            SheetState.Waiting -> Icon(Icons.Filled.Schedule, "En espera", tint = R.muted)
            SheetState.Reading -> CircularProgressIndicator(Modifier.size(20.dp), color = R.primary, strokeWidth = 2.dp)
            is SheetState.Added -> Icon(Icons.Filled.CheckCircle, "Añadida", tint = R.success)
            is SheetState.Duplicate -> Icon(Icons.Filled.CheckCircle, null, tint = R.muted)
            is SheetState.Review -> Icon(Icons.Filled.Error, null, tint = R.warnInk)
        }
    }
}

// endregion
// region Report

private val monthName = DateTimeFormatter.ofPattern("LLLL yyyy", Fmt.es)

/** What each driver delivered in a week or a month. */
@Composable
fun TeamReportPage(fleet: CompanyModel, onClose: () -> Unit) {
    var monthly by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var rows by remember { mutableStateOf<List<DriverReportDto>?>(null) }
    val from = if (monthly) date.withDayOfMonth(1) else date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val to = if (monthly) date.with(TemporalAdjusters.lastDayOfMonth()) else from.plusDays(6)
    val isLast = to >= LocalDate.now()
    LaunchedEffect(from, to) {
        rows = null
        rows = try { fleet.backend.report(fleet.id, from, to) } catch (e: CancellationException) { throw e } catch (e: Exception) { fleet.app.error = e.needsNetwork; emptyList() }
    }
    fun move(n: Long) { date = if (monthly) date.plusMonths(n) else date.plusWeeks(n) }

    CardPage("Informe del equipo", onClose) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.surface2).padding(4.dp)) {
            Segment(!monthly, Modifier.weight(1f), { monthly = false }) { Text("Semana", style = ts(14, FontWeight.SemiBold, R.ink)) }
            Segment(monthly, Modifier.weight(1f), { monthly = true }) { Text("Mes", style = ts(14, FontWeight.SemiBold, R.ink)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ move(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Anterior", tint = R.primary) }
            Text(
                if (monthly) from.format(monthName).replaceFirstChar { it.uppercase(Fmt.es) } else "${Day.short(from)} – ${Day.short(to)}",
                style = ts(17, FontWeight.Bold, R.ink), textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
            IconButton({ move(1) }, enabled = !isLast) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Siguiente", tint = if (isLast) R.line else R.primary) }
        }
        val all = rows
        when {
            all == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(40.dp), color = R.primary)
            all.isEmpty() -> Hero(Icons.Filled.BarChart, "Sin entregas", "En este periodo nadie salió con una ruta de la empresa.")
            else -> {
                if (all.size > 1) ReportCard("Todo el equipo", null, all.reduce(DriverReportDto::plus))
                all.forEach { r -> ReportCard(r.driver?.let { if (it.id == fleet.myId) "Tú" else it.name } ?: "Ya no están en la empresa", r.driver?.let { it.name to fleet.color(it.id) }, r) }
                Footnote("Cuenta las rutas que ya salieron, por el día en que estaban previstas.")
            }
        }
    }
}

@Composable
private fun ReportCard(name: String, who: Pair<String, Color>?, r: DriverReportDto) = RowCard {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            who?.let { (n, color) -> Avatar(n, color) }
            Text(name, style = ts(17, FontWeight.Bold, R.ink), modifier = Modifier.weight(1f))
            r.rate?.let { Text(it, style = ts(17, FontWeight.Black, R.softInk)) }
        }
        Row {
            ReportNumber(r.delivered, "Entregadas", R.success, Modifier.weight(1f))
            ReportNumber(r.failed, "No entregadas", if (r.failed > 0) R.danger else R.ink, Modifier.weight(1f))
            ReportNumber(r.skipped, "Saltadas", R.ink, Modifier.weight(1f))
        }
        Text(listOfNotNull(if (r.routes == 1) "1 ruta" else "${r.routes} rutas", if (r.distanceM > 0) Fmt.distance(r.distanceM) else null, if (r.timeS > 0) Fmt.duration(r.timeS) else null).joinToString(" · "), style = ts(13, color = R.muted))
    }
}

@Composable
private fun ReportNumber(value: Int, label: String, color: Color, modifier: Modifier) = Column(modifier) {
    Text("$value", style = ts(22, FontWeight.Black, color))
    Text(label, style = ts(12, color = R.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// endregion
