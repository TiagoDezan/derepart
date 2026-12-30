package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.Fmt
import app.rutea.android.core.GeocodeCandidate
import app.rutea.android.core.LatLng
import app.rutea.android.core.Priority
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.meters
import kotlinx.coroutines.launch

/** Where the route starts: the driver's location by default, or an address they choose. */
@Composable
fun StartPointCard(model: AppModel) {
    var picking by remember { mutableStateOf(false) }
    val label = model.route?.takeIf { it.status != RouteStatus.COMPLETED }?.start?.label?.takeIf { it.isNotBlank() } ?: "Mi ubicación"
    ChoiceRow(Icons.Filled.MyLocation, "Salida", label) { picking = true }
    if (picking) StartPicker(model, onDismiss = { picking = false }) { model.scope.launch { model.setStart(it) } }
}

/** Which stop the route begins with: the one the plan suggests, or any other the driver prefers. */
@Composable
fun FirstStopCard(model: AppModel, onPick: (DeliveryDto?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    ChoiceRow(Icons.Filled.Flag, "Primera parada", (model.firstStop ?: model.route?.current?.takeIf { model.isFree })?.line1 ?: "La más eficiente", enabled = !model.busy) { picking = true }
    if (picking) {
        val footer = if (model.isFree) "Las demás paradas siguen en el mismo orden." else "Las demás paradas se reordenan a partir de la que elijas."
        StopPicker(model, "Primera parada", footer, automatic = !model.isFree, onDismiss = { picking = false }, onPick = onPick)
    }
}

@Composable
fun ChoiceRow(icon: ImageVector, title: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(R.surface).border(1.dp, R.line, shape).clickable(enabled = enabled, onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(R.soft), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = R.softInk, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = ts(12, FontWeight.Bold, R.muted))
            Text(value, style = ts(15, FontWeight.SemiBold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("Cambiar", style = ts(14, FontWeight.Bold, R.primary))
    }
}

/** Any open stop of the route, in its current order. `automatic` offers "let the app decide" (null). */
@Composable
fun StopPicker(
    model: AppModel, title: String, footer: String, automatic: Boolean = false, hidden: String? = null, onDismiss: () -> Unit, onPick: (DeliveryDto?) -> Unit,
) {
    val here = model.location.last.value?.let { LatLng(it.latitude, it.longitude) }
    PickerSheet(title, onDismiss) {
        if (automatic) {
            PickRow(chosen = model.firstStop == null, onClick = { onDismiss(); onPick(null) }) {
                Icon(Icons.Filled.AutoAwesome, null, tint = R.primary, modifier = Modifier.size(24.dp))
                Text("La más eficiente", style = ts(16, FontWeight.SemiBold, R.primary), modifier = Modifier.weight(1f))
            }
        }
        model.route?.ordered.orEmpty().forEachIndexed { idx, d ->
            if (!d.status.isOpen || d.id == hidden) return@forEachIndexed
            val first = model.firstStop ?: model.route?.current?.takeIf { model.isFree }
            PickRow(chosen = hidden == null && first?.id == d.id, onClick = { onDismiss(); onPick(d) }) {
                StopDot(d.sequence ?: (idx + 1), d.status, d.priority)
                Column(Modifier.weight(1f)) {
                    Text(d.line1, style = ts(16, FontWeight.SemiBold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val away = d.position?.let { p -> here?.meters(p) }
                    Text(
                        listOfNotNull(d.recipientName, d.city, d.priority.takeIf { it != Priority.NORMAL }?.label, away?.let { "a ${Fmt.distance(it)}" }).joinToString(" · "),
                        style = ts(13, color = R.muted), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(footer, style = ts(13, color = R.muted), modifier = Modifier.padding(top = 8.dp))
    }
}

/** Pick the start: current location (null) or a searched address. */
@Composable
fun StartPicker(model: AppModel, onDismiss: () -> Unit, onPick: (GeocodeCandidate?) -> Unit) {
    var text by remember { mutableStateOf("") }
    PickerSheet("Punto de salida", onDismiss) {
        PickRow(chosen = false, onClick = { onDismiss(); onPick(null) }) {
            Icon(Icons.Filled.MyLocation, null, tint = R.primary, modifier = Modifier.size(24.dp))
            Text("Usar mi ubicación actual", style = ts(16, FontWeight.SemiBold, R.primary), modifier = Modifier.weight(1f))
        }
        model.places.forEach { p ->
            PickRow(chosen = false, onClick = { onDismiss(); onPick(p.candidate().copy(formattedAddress = "${p.label}, ${p.address}")) }) { SavedPlaceLabel(p) }
        }
        Field("Dirección, tienda o lugar", text) { text = it }
        PlaceSuggestions(model, text) { p ->
            val c = p.candidate()
            onDismiss()
            onPick(if (p.isBusiness) c.copy(formattedAddress = "${p.name}, ${c.formattedAddress}") else c)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = R.background) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = ts(20, FontWeight.Black, R.ink), modifier = Modifier.weight(1f))
                TextButton(onDismiss) { Text("Cerrar", color = R.primary) }
            }
            content()
        }
    }
}

@Composable
fun PickRow(chosen: Boolean, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
        if (chosen) Icon(Icons.Filled.Check, "Elegida", tint = R.primary, modifier = Modifier.size(20.dp))
    }
}
