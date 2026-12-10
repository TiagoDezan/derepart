package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rutea.android.core.AppModel
import app.rutea.android.core.LatLng
import app.rutea.android.core.PlaceSuggestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Suggestions while the driver types: shops, public buildings and addresses, nearest first. */
@Composable
fun PlaceSuggestions(model: AppModel, text: String, onPick: (PlaceSuggestion) -> Unit) {
    val query = text.trim()
    var places by remember { mutableStateOf(emptyList<PlaceSuggestion>()) }
    LaunchedEffect(query) {
        if (query.length < 3) { places = emptyList(); return@LaunchedEffect }
        delay(300) // one search per pause, not per letter
        places = try {
            model.backend.suggest(query, model.searchCenter).take(5)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    if (places.isEmpty() || query.length < 3) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.surface).border(1.dp, R.line, RoundedCornerShape(14.dp))) {
        places.forEach { p ->
            Row(
                Modifier.fillMaxWidth().clickable { places = emptyList(); onPick(p) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.Place, null, tint = R.primary, modifier = Modifier.size(22.dp))
                Column {
                    Text(p.name, style = ts(15, FontWeight.SemiBold, R.ink), maxLines = 1)
                    if (p.detail.isNotBlank()) Text(p.detail, style = ts(13, color = R.muted), maxLines = 2)
                }
            }
        }
    }
}

@Composable
fun MapLink(text: String, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Place, null, tint = R.primary, modifier = Modifier.size(18.dp))
        Text(text, style = ts(14, FontWeight.SemiBold, R.primary), modifier = Modifier.padding(start = 6.dp))
    }
}

/** The map moves under a fixed pin: easier than dragging a small marker with one thumb. */
@Composable
fun PointPicker(start: LatLng, onDismiss: () -> Unit, onPick: (LatLng) -> Unit) {
    var center by remember { mutableStateOf(start) }
    val origin = remember { org.maplibre.android.geometry.LatLng(start.lat, start.lng) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(R.surface)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                RouteMap(null, Modifier.fillMaxSize(), interactive = true, showUser = false, single = origin, onCenter = { center = LatLng(it.latitude, it.longitude) })
                // The tip of the pin, not its middle, marks the spot.
                Icon(Icons.Filled.Place, null, tint = R.primary, modifier = Modifier.align(Alignment.Center).size(52.dp).offset(y = (-22).dp))
                Box(Modifier.statusBarsPadding().padding(16.dp)) { CircleIconButton(Icons.Filled.Close, "Cancelar", onClick = onDismiss) }
            }
            Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Mueve el mapa hasta que el marcador quede en el punto de entrega.", style = ts(14, color = R.muted))
                PrimaryButton("Usar este punto") { onPick(center) }
            }
        }
    }
}
