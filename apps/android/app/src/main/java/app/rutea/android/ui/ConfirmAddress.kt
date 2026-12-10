package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AddressFields
import app.rutea.android.core.AppModel
import app.rutea.android.core.GeocodeCandidate
import app.rutea.android.core.GeocodeResponse
import app.rutea.android.core.LatLng
import app.rutea.android.core.NewDelivery
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.PlaceSuggestion
import app.rutea.android.core.PlaceMemory
import app.rutea.android.core.Priority
import app.rutea.android.core.RecognitionResult
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.notes
import kotlinx.coroutines.launch

/** Where the coordinates of the stop come from. */
private sealed interface PointSource {
    data object Geocoder : PointSource
    /** A place close to the address, picked by the driver. */
    data class Nearby(val place: String) : PointSource
    /** The driver placed the pin. */
    data object Pin : PointSource
}

/**
 * Shows what was read and corrected; the driver confirms or edits before the stop is added.
 * An address the map doesn't know never blocks the stop: fix it and search again, pick a place
 * close to it (always labelled as approximate) or point at the spot on the map.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmAddressSheet(model: AppModel, result: RecognitionResult, rawText: String, onDone: () -> Unit) {
    val f = result.fields
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(f.recipientName.orEmpty()) }
    var street by remember { mutableStateOf(f.street.orEmpty()) }
    var number by remember { mutableStateOf(f.number.orEmpty()) }
    var complement by remember { mutableStateOf(f.complement.orEmpty()) }
    var postalCode by remember { mutableStateOf(f.postalCode.orEmpty()) }
    var city by remember { mutableStateOf(f.city.orEmpty()) }
    var phone by remember { mutableStateOf(f.phone.orEmpty()) }
    var priority by remember { mutableStateOf(if (f.notes?.lowercase()?.contains("urgente") == true) Priority.URGENT else Priority.NORMAL) }
    var hasDeadline by remember { mutableStateOf(false) }
    var hour by remember { mutableIntStateOf(14) }
    var minute by remember { mutableIntStateOf(0) }
    var pickTime by remember { mutableStateOf(false) }
    fun typed() = AddressFields(street.trim(), number.nilIfEmpty(), postalCode.nilIfEmpty(), city.nilIfEmpty())
    var candidate by remember { mutableStateOf<GeocodeCandidate?>(result.geocode?.best) }
    // The address the candidate answers to: editing any of it asks for a new search.
    var located by remember { mutableStateOf(if (candidate != null) typed() else null) }
    var source by remember { mutableStateOf<PointSource>(PointSource.Geocoder) }
    var current by remember { mutableStateOf(result) }
    var nearby by remember { mutableStateOf(result.geocode?.nearby.orEmpty()) }
    var suggestFor by remember { mutableStateOf("") }
    var pickingPoint by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(candidate == null) }
    var saving by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var packageSize by remember { mutableStateOf<app.rutea.android.core.PackageSize?>(null) }
    val isPro = model.store.isPro
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val ready = candidate != null && located == typed()
    val approximate = when (source) {
        PointSource.Geocoder -> candidate?.isApproximate == true
        is PointSource.Nearby -> true
        PointSource.Pin -> false
    }

    fun accept(c: GeocodeCandidate, from: PointSource) {
        candidate = c; source = from; located = typed(); nearby = emptyList(); suggestFor = ""; editing = false
    }

    fun search() {
        val address = typed()
        if (address.street.isBlank()) return
        suggestFor = ""
        scope.launch {
            searching = true
            val res = runCatching { model.backend.geocode(address) }.getOrNull()
            searching = false
            if (address != typed()) return@launch // edited meanwhile
            current = RecognitionResult(
                f.copy(street = address.street, number = address.number, postalCode = address.postalCode, city = address.city),
                confidence = 1.0, usedAi = result.usedAi, aiSuggested = false, geocode = res,
            )
            val best = res?.best
            if (best != null) accept(best, PointSource.Geocoder) else { candidate = null; source = PointSource.Geocoder; nearby = res?.nearby.orEmpty() }
        }
    }

    /** A suggestion picked while typing: it is the address the driver wants. */
    fun choose(p: PlaceSuggestion) {
        var c = p.candidate()
        if (p.isBusiness && name.isBlank()) name = p.name
        street = c.street.orEmpty()
        if (c.number != null) number = c.number.orEmpty() else if (number.isNotBlank()) c = c.copy(issues = listOf("number_missing"))
        postalCode = c.postalCode.orEmpty()
        city = c.city.orEmpty()
        current = RecognitionResult(
            f.copy(street = street, number = number.nilIfEmpty(), postalCode = c.postalCode, city = c.city),
            confidence = 1.0, usedAi = result.usedAi, aiSuggested = false, geocode = GeocodeResponse(if (c.isApproximate) "needs_review" else "ok", c, listOf(c)),
        )
        accept(c, PointSource.Geocoder)
    }

    /** The address to save. An approximate point never replaces what the label says. */
    fun resolved(c: GeocodeCandidate): AddressFields {
        val t = typed()
        if (source != PointSource.Geocoder || "street_mismatch" in c.issues) {
            return AddressFields(t.street.ifBlank { c.street ?: c.formattedAddress }, t.number, t.postalCode ?: c.postalCode, t.city ?: c.city)
        }
        return AddressFields(c.street ?: t.street, if (approximate) t.number ?: c.number else c.number ?: t.number, c.postalCode ?: t.postalCode, c.city ?: t.city)
    }

    fun approximatePlace(c: GeocodeCandidate) = (source as? PointSource.Nearby)?.place ?: c.formattedAddress

    fun save() {
        val c = candidate ?: return
        scope.launch {
            saving = true
            val a = resolved(c)
            val exact = source == PointSource.Geocoder && !approximate
            val line = listOf(listOfNotNull(a.street, a.number).joinToString(", "), listOfNotNull(a.postalCode, a.city).joinToString(" "))
                .filter { it.isNotBlank() }.joinToString(", ")
            val door = model.records.place(PlaceMemory.key(a.street, a.number, a.postalCode, a.city))?.point
            val d = NewDelivery(
                recipientName = name.nilIfEmpty(), phone = phone.nilIfEmpty(), street = a.street,
                number = a.number, complement = complement.nilIfEmpty(),
                postalCode = a.postalCode, city = a.city, province = c.province,
                country = c.country, formattedAddress = if (exact) c.formattedAddress else line, lat = c.lat, lng = c.lng, priority = priority,
                // The warning travels with the stop, so it is there when the driver arrives.
                packageSize = packageSize,
                notes = listOfNotNull(if (approximate && door == null) "Ubicación aproximada: ${approximatePlace(c)}" else null, f.notes).joinToString("\n").nilIfEmpty(),
                timeWindowEnd = if (hasDeadline) "%02d:%02d".format(hour, minute) else null,
                source = if (result.usedAi) "ai" else "ocr",
                confidence = (if (approximate) minOf(0.5, result.confidence) else result.confidence).coerceIn(0.0, 1.0),
            )
            val ok = model.addDelivery(d, isPro)
            saving = false
            if (ok) { model.vibrate(40); onDone() } else if (model.paywall != null) onDone()
        }
    }

    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = R.surface) {
      // The buttons stay under the scroll, so searching again is in reach while the keyboard is up.
      Column(Modifier.imePadding().navigationBarsPadding()) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        !ready || editing -> "REVISA LA DIRECCIÓN"
                        source == PointSource.Pin -> "PUNTO MARCADO EN EL MAPA"
                        approximate -> "UBICACIÓN APROXIMADA"
                        else -> "DIRECCIÓN ENCONTRADA"
                    },
                    style = ts(13, FontWeight.Bold, if (ready && !editing && !approximate) R.softInk else R.warnInk), modifier = Modifier.weight(1f),
                )
                Text(if (result.usedAi) "Leída con IA" else "Leída en el móvil", style = ts(12, FontWeight.SemiBold, R.muted))
            }

            val c = candidate
            if (editing || c == null) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Destinatario", name) { name = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field("Calle o nombre del lugar", street, Modifier.weight(1f)) { street = it; suggestFor = it }
                        Field("Nº", number, Modifier.width(84.dp)) { number = it }
                    }
                    PlaceSuggestions(model, if (suggestFor.length < 3) "" else "$suggestFor $city".trim()) { choose(it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field("Piso, puerta", complement, Modifier.weight(1f)) { complement = it }
                        Field("C. P.", postalCode, Modifier.width(110.dp), KeyboardType.Number) { postalCode = it }
                    }
                    Field("Localidad", city) { city = it }
                    Field("Teléfono", phone, keyboard = KeyboardType.Phone) { phone = it }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val a = resolved(c)
                    Text(listOf(a.street, a.number.orEmpty(), complement).filter { it.isNotEmpty() }.joinToString(", "), style = ts(20, FontWeight.Black, R.ink))
                    Text(listOfNotNull(a.postalCode, a.city).joinToString(" "), style = ts(15, color = R.muted))
                    if (name.isNotEmpty()) Text(name, style = ts(15, FontWeight.SemiBold, R.ink), modifier = Modifier.padding(top = 2.dp))
                    if (source == PointSource.Geocoder && !approximate) c.corrections.forEach { corr -> Text("${corr.from ?: "—"} → ${corr.to ?: "—"}", style = ts(13, color = R.muted)) }
                }
                if (approximate) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.warnBg).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("No es la dirección exacta", style = ts(15, FontWeight.Bold, R.warnInk))
                        Text(
                            "El mapa marca un punto cercano: ${approximatePlace(c)}. Compruébalo antes de confirmar o ajusta el punto.",
                            style = ts(14, color = R.warnInk),
                        )
                    }
                }
                RouteMap(
                    null, Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(16.dp)), interactive = false,
                    single = org.maplibre.android.geometry.LatLng(c.lat, c.lng),
                )
                MapLink("Ajustar el punto en el mapa") { pickingPoint = true }
            }

            if (c == null) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(R.warnBg).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("No encontramos la dirección exacta", style = ts(15, FontWeight.Bold, R.warnInk))
                    Text(
                        if (nearby.isEmpty()) "Corrige los datos y vuelve a buscar, o señala el punto en el mapa."
                        else "¿Te sirve alguno de estos lugares cercanos? Son aproximados, no la dirección de la etiqueta.",
                        style = ts(14, color = R.warnInk),
                    )
                    nearby.forEach { n ->
                        val title = listOfNotNull(n.street, n.number).joinToString(", ").ifBlank { n.formattedAddress }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(R.surface)
                                .clickable { accept(n, PointSource.Nearby(listOfNotNull(title, n.city).distinct().joinToString(", "))) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(title, style = ts(15, FontWeight.SemiBold, R.ink))
                                Text(listOfNotNull(n.postalCode, n.city).joinToString(" "), style = ts(13, color = R.muted))
                            }
                            Pill("Aproximada", R.warnBg, R.warnInk)
                        }
                    }
                    MapLink("Señalar en el mapa") { pickingPoint = true }
                }
            }

            if (source == PointSource.Geocoder) current.notes(skipNotFound = c == null).forEach { w -> Note(Icons.Filled.WarningAmber, w, R.warnInk) }
            if (result.aiUnavailable == true) {
                Note(Icons.Filled.AutoAwesome, "La lectura con IA no está disponible en este momento. Revisa la dirección antes de guardarla.", R.muted)
            }
            if (result.aiSuggested && !isPro) {
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { model.paywall = PaywallReason.AI }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = R.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Etiqueta difícil: léela con IA (Pro)", style = ts(14, FontWeight.SemiBold, R.primary))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Priority.entries.forEach { p ->
                    val on = priority == p
                    Text(
                        p.label, style = ts(13, FontWeight.SemiBold, if (on) R.onPrimary else R.ink),
                        modifier = Modifier.clip(CircleShape).background(if (on) R.primary else R.surface2).clickable { priority = p }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            PackageSizePicker(packageSize) { packageSize = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Entregar antes de una hora", style = ts(15, color = R.ink), modifier = Modifier.weight(1f))
                Switch(hasDeadline, { hasDeadline = it }, colors = SwitchDefaults.colors(checkedTrackColor = R.primary, checkedThumbColor = R.onPrimary))
            }
            if (hasDeadline) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hasta las", style = ts(15, color = R.ink), modifier = Modifier.weight(1f))
                    Text(
                        "%02d:%02d".format(hour, minute), style = ts(16, FontWeight.SemiBold, R.ink),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(R.surface2).clickable { pickTime = true }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!editing && candidate != null) SecondaryButton("Editar", Modifier.width(110.dp), height = 56.dp) { editing = true }
            PrimaryButton(
                if (!ready) "Buscar dirección" else if (approximate) "Usar ubicación aproximada" else "Confirmar y siguiente",
                Modifier.weight(1f), enabled = ready || street.isNotBlank(), loading = saving || searching,
            ) { if (ready) save() else search() }
        }
      }
    }

    if (pickingPoint) {
        val from = candidate ?: nearby.firstOrNull()
        val start = from?.let { LatLng(it.lat, it.lng) } ?: model.searchCenter ?: LatLng(36.62226, -4.49986)
        PointPicker(start, onDismiss = { pickingPoint = false }) { p ->
            pickingPoint = false
            val base = candidate ?: GeocodeCandidate(formattedAddress = "", lat = p.lat, lng = p.lng, score = 1.0)
            accept(base.copy(lat = p.lat, lng = p.lng), PointSource.Pin)
        }
    }

    if (pickTime) {
        val state = rememberTimePickerState(hour, minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = { TextButton({ hour = state.hour; minute = state.minute; pickTime = false }) { Text("Vale") } },
            dismissButton = { TextButton({ pickTime = false }) { Text("Cancelar") } },
            title = { Text("Entregar hasta las") },
            text = { TimeInput(state) },
        )
    }
}

@Composable
private fun Note(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp).padding(top = 2.dp))
        Spacer(Modifier.size(6.dp))
        Text(text, style = ts(13, color = color))
    }
}

@Composable
fun Field(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    TextField(
        value, onChange, modifier, placeholder = { Text(label, color = R.muted) }, singleLine = true, textStyle = ts(16, color = R.ink),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = R.surface2, unfocusedContainerColor = R.surface2,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = R.primary,
        ),
    )
}
