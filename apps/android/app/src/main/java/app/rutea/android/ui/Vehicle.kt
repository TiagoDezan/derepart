package app.rutea.android.ui

import app.rutea.android.core.VehicleIdentity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.AirportShuttle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.TruckSize
import app.rutea.android.core.VehicleDto
import app.rutea.android.core.VehicleType
import kotlinx.coroutines.launch

val VehicleType.icon: ImageVector
    get() = when (this) {
        VehicleType.CAR -> Icons.Filled.DirectionsCar
        VehicleType.MOTORBIKE -> Icons.Filled.TwoWheeler
        VehicleType.VAN -> Icons.Filled.AirportShuttle
        VehicleType.BICYCLE -> Icons.AutoMirrored.Filled.DirectionsBike
        VehicleType.TRUCK -> Icons.Filled.LocalShipping
        VehicleType.OTHER -> Icons.Filled.MoreHoriz
    }

/** "Vehículo: Moto — Cambiar", on the plan. */
@Composable
fun VehicleCard(model: AppModel) {
    var choosing by remember { mutableStateOf(false) }
    val type = model.currentVehicle ?: VehicleType.CAR
    ChoiceRow(type.icon, "Vehículo", type.label, enabled = !model.busy) { choosing = true }
    if (choosing) VehiclePage(model) { choosing = false }
}

/** What the driver goes in, and the size of the truck. */
@Composable
fun VehiclePage(model: AppModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val mine = model.vehicle
    var type by remember { mutableStateOf(mine?.type ?: VehicleType.CAR) }
    var height by remember { mutableStateOf(text(mine?.truck?.heightM)) }
    var width by remember { mutableStateOf(text(mine?.truck?.widthM)) }
    var length by remember { mutableStateOf(text(mine?.truck?.lengthM)) }
    var weight by remember { mutableStateOf(text(mine?.truck?.weightT)) }
    var identity by remember { mutableStateOf(mine?.identity ?: VehicleIdentity()) }
    var saving by remember { mutableStateOf(false) }
    val ofCompany = model.companies.isNotEmpty()
    // Same limits as the server.
    val valid = type != VehicleType.TRUCK || (ok(height, 1.0..5.0) && ok(width, 1.0..4.0) && ok(length, 2.0..30.0) && ok(weight, 0.5..100.0))

    Page("Vehículo", onClose) {
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Section(null) {
                // A type the server no longer offers stays visible while it is the driver's own.
                VehicleType.entries.filter { it in model.vehicleTypes || it == mine?.type }.forEachIndexed { i, t ->
                    if (i > 0) Divider()
                    Item(t.label, leading = { Icon(t.icon, null, tint = R.softInk) }, trailing = { if (type == t) Icon(Icons.Filled.Check, "Seleccionado", tint = R.primary) }) { type = t }
                }
            }
            Hint("La ruta, los tiempos y el GPS de Rutea se calculan para este vehículo.")
            Section(null) { VehicleIdentityFields(identity, capacity = ofCompany) { identity = it } }
            Hint(if (model.companies.isEmpty()) "Es opcional: no cambia la ruta." else "Es opcional: no cambia la ruta. Tu empresa también lo ve.")
            if (type == VehicleType.TRUCK) {
                Section("Medidas del camión") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Size("Altura (m)", height, 1.0..5.0) { height = it }
                        Size("Anchura (m)", width, 1.0..4.0) { width = it }
                        Size("Longitud (m)", length, 2.0..30.0) { length = it }
                        Size("Peso total (t)", weight, 0.5..100.0) { weight = it }
                    }
                }
                Hint("Con la carga incluida. Lo que dejes vacío se calcula con las medidas de un camión grande.")
                Hint("Los límites de altura y peso salen de OpenStreetMap y pueden faltar o estar anticuados. Respeta siempre las señales.", warn = true)
                Hint("Waze y Google Maps te guían como a un coche. Para el camión, usa el GPS de Rutea.", warn = true)
            }
        }
        PrimaryButton("Guardar", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), enabled = valid, loading = saving) {
            scope.launch {
                saving = true
                val v = (mine ?: VehicleDto()).copy(type = type, plate = identity.plate.orEmpty(), brand = identity.brand.orEmpty(), model = identity.model.orEmpty(), capacity = identity.capacity)
                val done = model.saveVehicle(if (type == VehicleType.TRUCK) v.copy(truck = TruckSize(number(height), number(width), number(length), number(weight))) else v)
                saving = false
                if (done) onClose()
            }
        }
    }
}

/** Plate, brand and model; the same three wherever a vehicle is written. `capacity`: only where a company uses it. */
@Composable
fun VehicleIdentityFields(v: VehicleIdentity, capacity: Boolean, onChange: (VehicleIdentity) -> Unit) {
    IdentityRow("Matrícula", v.plate.orEmpty(), KeyboardCapitalization.Characters) { onChange(v.copy(plate = it.take(16))) }
    Divider()
    IdentityRow("Marca", v.brand.orEmpty(), KeyboardCapitalization.Words) { onChange(v.copy(brand = it.take(40))) }
    Divider()
    IdentityRow("Modelo", v.model.orEmpty(), KeyboardCapitalization.Words) { onChange(v.copy(model = it.take(40))) }
    if (capacity) {
        Divider()
        IdentityRow("Bultos que caben", v.capacity?.toString().orEmpty(), KeyboardCapitalization.None, KeyboardType.Number) { t ->
            onChange(v.copy(capacity = t.filter { it in '0'..'9' }.take(4).toIntOrNull()?.takeIf { it > 0 }))
        }
    }
}

@Composable
private fun IdentityRow(label: String, value: String, caps: KeyboardCapitalization, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = ts(16, FontWeight.Medium, R.ink))
        BasicTextField(
            value, onChange, Modifier.weight(1f).padding(vertical = 12.dp).semantics { contentDescription = label }, singleLine = true,
            textStyle = ts(16, color = R.ink).copy(textAlign = TextAlign.End), cursorBrush = SolidColor(R.primary),
            keyboardOptions = KeyboardOptions(capitalization = caps, autoCorrectEnabled = false, keyboardType = keyboard),
            decorationBox = { field -> Box(contentAlignment = Alignment.CenterEnd) { if (value.isEmpty()) Text("—", style = ts(16, color = R.muted)); field() } },
        )
    }
}

@Composable
private fun Hint(text: String, warn: Boolean = false) =
    Text(text, style = ts(13, color = if (warn) R.warnInk else R.muted), modifier = Modifier.padding(horizontal = 14.dp).padding(top = 10.dp))

@Composable
private fun Size(label: String, value: String, range: ClosedFloatingPointRange<Double>, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = ts(16, FontWeight.Medium, if (ok(value, range)) R.ink else R.danger), modifier = Modifier.weight(1f))
        Field("—", value, Modifier.width(110.dp), KeyboardType.Decimal, onChange)
    }
}

private fun number(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()
private fun text(d: Double?): String = d?.toBigDecimal()?.stripTrailingZeros()?.toPlainString()?.replace('.', ',').orEmpty()
private fun ok(s: String, range: ClosedFloatingPointRange<Double>) = s.isBlank() || number(s)?.let { it in range } == true
