package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import app.rutea.android.core.ApiError
import app.rutea.android.core.AppModel
import app.rutea.android.core.GeocodeCandidate
import app.rutea.android.core.NewDelivery
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.Priority
import app.rutea.android.core.RecognitionResult
import app.rutea.android.core.nilIfEmpty
import kotlinx.coroutines.launch

/** Shows what was read and corrected; the driver confirms or edits before the stop is added. */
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
    var candidate by remember { mutableStateOf<GeocodeCandidate?>(result.geocode?.best) }
    var editing by remember { mutableStateOf(candidate == null) }
    var saving by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val isPro = model.store.isPro
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun search() {
        val q = listOf(street, number, postalCode, city).filter { it.isNotBlank() }.joinToString(" ")
        if (q.isBlank()) return
        scope.launch {
            searching = true
            val best = runCatching { model.backend.geocode(q) }.getOrNull()?.best
            searching = false
            if (best != null) { candidate = best; editing = false } else model.error = ApiError("ADDRESS_NOT_FOUND").message
        }
    }

    fun save() {
        val c = candidate ?: return
        scope.launch {
            saving = true
            val d = NewDelivery(
                recipientName = name.nilIfEmpty(), phone = phone.nilIfEmpty(), street = c.street ?: street,
                number = c.number ?: number.nilIfEmpty(), complement = complement.nilIfEmpty(),
                postalCode = c.postalCode ?: postalCode.nilIfEmpty(), city = c.city ?: city.nilIfEmpty(), province = c.province,
                country = c.country, formattedAddress = c.formattedAddress, lat = c.lat, lng = c.lng, priority = priority,
                timeWindowEnd = if (hasDeadline) "%02d:%02d".format(hour, minute) else null,
                source = if (result.usedAi) "ai" else "ocr", confidence = result.confidence.coerceIn(0.0, 1.0),
            )
            val ok = model.addDelivery(d, isPro)
            saving = false
            if (ok) { model.vibrate(40); onDone() } else if (model.paywall != null) onDone()
        }
    }

    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet, containerColor = R.surface) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (candidate != null) "DIRECCIÓN ENCONTRADA" else "REVISA LA DIRECCIÓN",
                    style = ts(13, FontWeight.Bold, if (candidate != null) R.softInk else R.warnInk), modifier = Modifier.weight(1f),
                )
                Text(if (result.usedAi) "Leída con IA" else "Leída en el móvil", style = ts(12, FontWeight.SemiBold, R.muted))
            }

            val c = candidate
            if (editing || c == null) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field("Destinatario", name) { name = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field("Calle", street, Modifier.weight(1f)) { street = it }
                        Field("Nº", number, Modifier.width(84.dp)) { number = it }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field("Piso, puerta", complement, Modifier.weight(1f)) { complement = it }
                        Field("C. P.", postalCode, Modifier.width(110.dp), KeyboardType.Number) { postalCode = it }
                    }
                    Field("Localidad", city) { city = it }
                    Field("Teléfono", phone, keyboard = KeyboardType.Phone) { phone = it }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val line = listOf(c.street ?: street, c.number ?: number).filter { it.isNotEmpty() }.joinToString(", ") +
                        (if (complement.isEmpty()) "" else ", $complement")
                    Text(line, style = ts(20, FontWeight.Black, R.ink))
                    Text(listOfNotNull(c.postalCode, c.city).joinToString(" "), style = ts(15, color = R.muted))
                    if (name.isNotEmpty()) Text(name, style = ts(15, FontWeight.SemiBold, R.ink), modifier = Modifier.padding(top = 2.dp))
                    c.corrections.forEach { corr -> Text("${corr.from ?: "—"} → ${corr.to ?: "—"}", style = ts(13, color = R.muted)) }
                }
                RouteMap(
                    null, Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(16.dp)), interactive = false,
                    single = org.maplibre.android.geometry.LatLng(c.lat, c.lng),
                )
            }

            (result.warnings + (result.geocode?.messages ?: emptyList())).forEach { w -> Note(Icons.Filled.WarningAmber, w, R.warnInk) }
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

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(if (editing) "Buscar" else "Editar", Modifier.width(120.dp), height = 56.dp) { if (editing) search() else editing = true }
                PrimaryButton("Confirmar y siguiente", Modifier.weight(1f), enabled = candidate != null, loading = saving || searching) { save() }
            }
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
