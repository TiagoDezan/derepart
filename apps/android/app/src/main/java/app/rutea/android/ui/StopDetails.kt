package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.Fmt
import app.rutea.android.core.LatLng
import app.rutea.android.core.PackageSize
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.SavedPlaceDto
import app.rutea.android.core.companyOf
import app.rutea.android.core.door
import app.rutea.android.core.fresh
import app.rutea.android.core.load
import app.rutea.android.core.proves
import app.rutea.android.core.saveDoor
import app.rutea.android.core.sharedProof
import app.rutea.android.core.window
import app.rutea.android.core.meters
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.placeKey
import kotlinx.coroutines.launch

/** Phone, notes and size of a stop that is already in the route, and what is remembered about its address. */
@Composable
fun StopDetails(model: AppModel, d: DeliveryDto, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val company = model.companyOf(d)
    val shared = model.fresh(d).sharedProof
    var phone by remember { mutableStateOf(d.phone.orEmpty()) }
    var notes by remember { mutableStateOf(d.notes.orEmpty()) }
    var size by remember { mutableStateOf(d.packageSize) }
    var placeNote by remember { mutableStateOf(model.door(d).note.orEmpty()) }
    var window by remember { mutableStateOf(d.window) }
    var load by remember { mutableStateOf(d.load) }
    var keeping by remember { mutableStateOf<SavedPlaceDto?>(null) }
    var saving by remember { mutableStateOf(false) }
    var proof by remember { mutableStateOf(false) }

    fun save() {
        scope.launch {
            saving = true
            val door = model.door(d)
            val kept = placeNote.nilIfEmpty() == door.note || model.saveDoor(d, placeNote.nilIfEmpty(), door.point)
            // What is known of the door travels apart: without other changes there is nothing else to send.
            val same = phone.nilIfEmpty() == d.phone && notes.nilIfEmpty() == d.notes && size == d.packageSize && window == d.window && load == d.load
            val ok = kept && (same || model.updateDetails(d, phone.nilIfEmpty(), notes.nilIfEmpty(), size, window, if (company == null) null else load))
            saving = false
            if (ok) onClose()
        }
    }

    Page("Detalles de la parada", onClose, background = R.surface) {
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                d.recipientName?.let { Text(it, style = ts(15, FontWeight.SemiBold, R.muted)) }
                Text(d.line1, style = ts(20, FontWeight.Black, R.ink))
                Text(d.line2, style = ts(15, color = R.muted))
            }
            if (company != null) StopLoadFields(model, load) { load = it }
            PackageSizePicker(size) { size = it }
            TimeWindowFields(window) { window = it }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field("Teléfono del destinatario", phone, keyboard = KeyboardType.Phone) { phone = it }
                NoteField("Notas: portal, conserjería, horario…", notes) { notes = it }
            }
            if (d.placeKey != null) PlaceMemoryFields(model, d, placeNote) { placeNote = it }
            SavedPlaceDto.of(d)?.takeIf { p -> model.places.none { it.address == p.address } }?.let { p ->
                SecondaryButton("Guardar en Mis lugares", Modifier.fillMaxWidth(), height = 48.dp, icon = Icons.Filled.BookmarkBorder) { keeping = p }
            }
            if (d.status == DeliveryStatus.DELIVERED || model.records.proofs[d.id] != null || shared != null) {
                SecondaryButton(if (model.records.proofs[d.id] == null && shared == null) "Añadir comprobante" else "Ver comprobante", Modifier.fillMaxWidth(), height = 48.dp, icon = Icons.Filled.Verified) {
                    if (model.records.proofs[d.id] != null || model.proves(company)) proof = true else model.pro(PaywallReason.PROOF) { proof = true }
                }
            }
        }
        PrimaryButton("Guardar", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), enabled = window.valid, loading = saving, onClick = ::save)
    }
    keeping?.let { SavedPlaceEditor(model, it) { keeping = null } }
    if (proof) {
        val p = model.records.proofs[d.id]
        when {
            p != null -> ProofPage(model, p) { proof = false }
            shared != null -> ProofPage(model, shared, d.routeId) { proof = false }
            else -> ProofCapture(model, d, company) { proof = false }
        }
    }
}

/** Chips to pick the parcel size; tapping the selected one clears it. */
@Composable
fun PackageSizePicker(size: PackageSize?, onPick: (PackageSize?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Tamaño del paquete", style = ts(13, FontWeight.Bold, R.muted))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PackageSize.entries.forEach { s ->
                val on = size == s
                Text(
                    s.label, style = ts(13, FontWeight.SemiBold, if (on) R.onPrimary else R.ink),
                    modifier = Modifier.clip(CircleShape).background(if (on) R.primary else R.surface2).semantics { selected = on }
                        .clickable { onPick(if (on) null else s) }.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
fun NoteField(label: String, value: String, onChange: (String) -> Unit) {
    TextField(
        value, onChange, Modifier.fillMaxWidth(), placeholder = { Text(label, color = R.muted) }, minLines = 2, maxLines = 5, textStyle = ts(16, color = R.ink),
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = R.surface2, unfocusedContainerColor = R.surface2,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = R.primary,
        ),
    )
}

/** Kept for the address, not for this parcel: it comes back with the next delivery there. */
@Composable
private fun PlaceMemoryFields(model: AppModel, d: DeliveryDto, note: String, onNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var far by remember { mutableStateOf<LatLng?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val door = model.door(d)
    val ofCompany = model.companyOf(d) != null
    fun distance(p: LatLng) = d.position?.let { p.meters(it) } ?: 0.0
    fun save(p: LatLng) { scope.launch { if (model.saveDoor(d, if (ofCompany) note.nilIfEmpty() else door.note, p)) model.vibrate(40) } }
    fun locate() {
        scope.launch {
            searching = true; problem = null
            val l = model.location.precise()
            searching = false
            if (l == null) { problem = "No encontramos tu posición con precisión. Sal a un lugar abierto e inténtalo otra vez."; return@launch }
            val p = LatLng(l.latitude, l.longitude)
            if (distance(p) > 300) far = p else save(p)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Para la próxima vez en esta dirección", style = ts(13, FontWeight.Bold, R.muted))
        NoteField("Código del portal, timbre, por dónde entrar…", note, onNote)
        if (door.point != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PinDrop, null, tint = R.softInk, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(6.dp))
                Text("Punto exacto guardado", style = ts(15, FontWeight.SemiBold, R.softInk), modifier = Modifier.weight(1f))
                TextButton({ scope.launch { model.saveDoor(d, door.note, null) } }) { Text("Quitar", color = R.primary) }
            }
        } else if (model.companyDraft == null) {  // who plans the route isn't at the door
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = !searching) { locate() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (searching) CircularProgressIndicator(Modifier.size(20.dp), color = R.primary, strokeWidth = 2.dp) else Icon(Icons.Filled.PinDrop, null, tint = R.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text("Estoy en la puerta: guardar el punto exacto", style = ts(15, FontWeight.SemiBold, R.primary))
            }
        }
        problem?.let { Text(it, style = ts(13, color = R.warnInk)) }
        Text(
            when {
                !ofCompany -> "Se guarda solo en este móvil."
                door.by != null -> "Lo ve todo el equipo. Guardado por ${door.by}."
                else -> "Lo ve todo el equipo cuando va a esta dirección."
            },
            style = ts(13, color = R.muted),
        )
    }
    far?.let { p ->
        AlertDialog(
            onDismissRequest = { far = null },
            title = { Text("¿Guardar este punto?") }, text = { Text("Estás a ${Fmt.distance(distance(p))} de la dirección.") },
            confirmButton = { TextButton({ save(p); far = null }) { Text("Guardar este punto") } },
            dismissButton = { TextButton({ far = null }) { Text("Cancelar") } },
        )
    }
}
