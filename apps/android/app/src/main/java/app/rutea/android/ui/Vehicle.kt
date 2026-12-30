package app.rutea.android.ui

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
    var saving by remember { mutableStateOf(false) }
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
                val v = (mine ?: VehicleDto()).copy(type = type)
                val done = model.saveVehicle(if (type == VehicleType.TRUCK) v.copy(truck = TruckSize(number(height), number(width), number(length), number(weight))) else v)
                saving = false
                if (done) onClose()
            }
        }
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
