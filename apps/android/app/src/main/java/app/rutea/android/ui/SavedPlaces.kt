package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.LatLng
import app.rutea.android.core.PlaceKind
import app.rutea.android.core.SavedPlaceDto
import kotlinx.coroutines.launch

val PlaceKind.icon: ImageVector
    get() = when (this) {
        PlaceKind.WAREHOUSE -> Icons.Filled.Warehouse
        PlaceKind.OFFICE -> Icons.Filled.Business
        PlaceKind.CUSTOMER -> Icons.Filled.Person
        PlaceKind.HOME -> Icons.Filled.Home
        PlaceKind.OTHER -> Icons.Filled.Place
    }

/** Warehouses, offices and frequent addresses: a tap away when choosing the start or adding a stop. */
@Composable
fun SavedPlacesPage(model: AppModel, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<SavedPlaceDto?>(null) }
    Page("Mis lugares", onClose) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text(
                "Guarda tu almacén, tu oficina y las direcciones a las que vas a menudo.",
                style = ts(15, color = R.muted), modifier = Modifier.padding(horizontal = 4.dp),
            )
            Section(null) {
                model.places.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { editing = p }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) { SavedPlaceLabel(p) }
                    Divider()
                }
                Item("Añadir lugar", color = R.primary, leading = { Icon(Icons.Filled.Add, null, tint = R.primary) }) { editing = SavedPlaceDto(kind = PlaceKind.WAREHOUSE) }
            }
        }
    }
    editing?.let { SavedPlaceEditor(model, it) { editing = null } }
}

@Composable
fun RowScope.SavedPlaceLabel(p: SavedPlaceDto) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(R.soft), contentAlignment = Alignment.Center) {
        Icon(p.kind.icon, null, tint = R.softInk, modifier = Modifier.size(18.dp))
    }
    Column(Modifier.weight(1f)) {
        Text(p.label, style = ts(15, FontWeight.SemiBold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(p.address, style = ts(13, color = R.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The saved places in a row of buttons, above a search field. */
@Composable
fun SavedPlaceChips(model: AppModel, onPick: (SavedPlaceDto) -> Unit) {
    if (model.places.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        model.places.forEach { p ->
            Row(
                Modifier.heightIn(min = 48.dp).clip(CircleShape).background(R.soft).clickable { onPick(p) }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(p.kind.icon, null, tint = R.softInk, modifier = Modifier.size(16.dp))
                Text(p.label, style = ts(14, FontWeight.SemiBold, R.softInk), maxLines = 1)
            }
        }
    }
}

@Composable
fun SavedPlaceEditor(model: AppModel, initial: SavedPlaceDto, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var place by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var pickingPoint by remember { mutableStateOf(false) }

    Page(if (initial.id.isEmpty()) "Añadir lugar" else "Editar lugar", onClose, background = R.surface) {
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceKind.entries.forEach { k ->
                    val on = place.kind == k
                    Text(
                        k.label, style = ts(13, FontWeight.SemiBold, if (on) R.onPrimary else R.ink),
                        modifier = Modifier.clip(CircleShape).background(if (on) R.primary else R.surface2).semantics { selected = on }
                            .clickable { place = place.copy(kind = k) }.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            Field("Nombre", place.label) { place = place.copy(label = it.take(60)) }
            Text("Dirección", style = ts(13, FontWeight.Bold, R.muted))
            if (place.address.isNotEmpty()) {
                Text(place.address, style = ts(16, FontWeight.SemiBold, R.ink))
                MapLink("Ajustar el punto en el mapa") { pickingPoint = true }
                TextButton({ query = place.address; place = place.copy(address = "") }) { Text("Cambiar dirección", color = R.primary) }
            } else {
                Field("Dirección, tienda o lugar", query) { query = it }
                PlaceSuggestions(model, query) { place = place.at(it) }
            }
            if (initial.id.isNotEmpty()) {
                TextButton({ scope.launch { model.deletePlace(initial); onClose() } }) { Text("Eliminar lugar", color = R.danger) }
            }
        }
        PrimaryButton("Guardar", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), enabled = place.address.isNotEmpty() && place.label.isNotBlank(), loading = saving) {
            scope.launch {
                saving = true
                val done = model.savePlace(place.copy(label = place.label.trim()))
                saving = false
                if (done) onClose()
            }
        }
    }
    if (pickingPoint) {
        PointPicker(LatLng(place.lat, place.lng), onDismiss = { pickingPoint = false }) { p -> pickingPoint = false; place = place.copy(lat = p.lat, lng = p.lng) }
    }
}
