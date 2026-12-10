package app.rutea.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.DaySummary
import app.rutea.android.core.Fmt
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.RouteSummaryDto
import app.rutea.android.core.StatsDto
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

@Composable
private fun ScreenTitle(text: String) =
    Text(text, style = ts(34, FontWeight.Black, R.ink), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp))

/** Route history. Free plan shows the last 7 days; Pro shows everything. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RutasScreen(model: AppModel) {
    var routes by remember { mutableStateOf<List<RouteSummaryDto>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var day by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val isPro = model.store.isPro

    suspend fun load() {
        routes = runCatching { model.backend.routes() }.getOrDefault(emptyList())
        loaded = true
    }
    LaunchedEffect(model.session) { load() }
    val limit = Instant.now().minus(7, ChronoUnit.DAYS)
    val visible = if (isPro) routes else routes.filter { (Fmt.parse(it.createdAt) ?: Instant.now()) >= limit }

    Column(Modifier.fillMaxSize().background(R.background).statusBarsPadding()) {
        day?.let { DaySummaryPage(model, it) { day = null } }
        ScreenTitle("Rutas")
        PullToRefreshBox(refreshing, { scope.launch { refreshing = true; load(); refreshing = false } }, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (loaded && routes.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Map, null, tint = R.muted, modifier = Modifier.size(48.dp))
                        Text("Todavía no hay rutas", style = ts(18, FontWeight.Bold, R.ink))
                        Text("Escanea tus etiquetas para crear la primera.", style = ts(15, color = R.muted), textAlign = TextAlign.Center)
                    }
                }
                items(visible, key = { it.id }) { r ->
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        Card(Modifier.combinedClickable(onClickLabel = "Resumen del día", onClick = { day = DaySummary.dayOf(r.startedAt ?: r.createdAt) }, onLongClick = { menu = true }), padding = 14.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(r.name, style = ts(16, FontWeight.Bold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                val done = r.status == RouteStatus.COMPLETED
                                Pill(r.status.label, if (done) R.soft else R.surface2, if (done) R.softInk else R.ink)
                            }
                            Spacer(Modifier.size(6.dp))
                            Text(
                                "${Fmt.day(r.createdAt)} · ${r.deliveriesDone}/${r.deliveriesTotal} entregas · ${Fmt.distance(r.plannedDistanceM)}",
                                style = ts(14, color = R.muted),
                            )
                        }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Borrar", color = R.danger) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = R.danger) },
                                onClick = {
                                    menu = false
                                    scope.launch {
                                        runCatching { model.backend.deleteRoute(r.id) }
                                        if (model.route?.id == r.id) model.updateRoute(null)
                                        load()
                                    }
                                },
                            )
                        }
                    }
                }
                if (!isPro && routes.size > visible.size) item {
                    Row(
                        Modifier.fillMaxWidth().clip(CircleShape).clickable { model.paywall = PaywallReason.HISTORY }.padding(14.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Lock, null, tint = R.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Ver todo el historial con Pro", style = ts(15, FontWeight.SemiBold, R.primary))
                    }
                }
                if (visible.isNotEmpty()) item {
                    Text("Mantén pulsada una ruta para borrarla.", style = ts(12, color = R.muted), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResumenScreen(model: AppModel) {
    var stats by remember { mutableStateOf<StatsDto?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isPro = model.store.isPro
    LaunchedEffect(model.session) { stats = runCatching { model.backend.stats() }.getOrNull() }

    Column(Modifier.fillMaxSize().background(R.background).statusBarsPadding()) {
        ScreenTitle("Resumen")
        PullToRefreshBox(
            refreshing, { scope.launch { refreshing = true; stats = runCatching { model.backend.stats() }.getOrNull(); refreshing = false } },
            Modifier.weight(1f),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val s = stats
                if (s == null) {
                    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = R.primary) }
                    return@Column
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile("${s.deliveriesDone}", "entregas", Modifier.weight(1f))
                    Tile(s.successRate?.let { "${(it * 100).roundToInt()} %" } ?: "—", "con éxito", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile(Fmt.distance(s.distanceKm * 1000), "recorridos", Modifier.weight(1f))
                    Tile("${s.routes}", "rutas", Modifier.weight(1f))
                }
                Box(contentAlignment = Alignment.Center) {
                    Card(if (isPro) Modifier else Modifier.blur(6.dp)) {
                        Text("Ahorro por optimizar", style = ts(17, FontWeight.Black, R.ink))
                        Spacer(Modifier.size(10.dp))
                        Saving("Distancia", "≈ ${Fmt.distance(s.savedDistanceKm * 1000)}")
                        Saving("Tiempo", "≈ ${Fmt.duration(s.savedDurationS)}")
                        s.savedFuelL?.let { Saving("Combustible", "≈ ${Fmt.number1(it)} l") }
                        Spacer(Modifier.size(6.dp))
                        Text("Comparado con el orden en que añadiste las paradas, con el mismo motor de rutas.", style = ts(12, color = R.muted))
                    }
                    if (!isPro) {
                        Row(
                            Modifier.clip(CircleShape).background(R.primary).clickable { model.paywall = PaywallReason.HISTORY }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Lock, null, tint = R.onPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Estadísticas completas con Pro", style = ts(15, FontWeight.Bold, R.onPrimary))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(value: String, label: String, modifier: Modifier) {
    Card(modifier) {
        Text(value, style = ts(26, FontWeight.Black, R.ink), maxLines = 1)
        Text(label, style = ts(13, color = R.muted))
    }
}

@Composable
private fun Saving(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = ts(15, color = R.muted), modifier = Modifier.weight(1f))
        Text(value, style = ts(16, FontWeight.Bold, R.success))
    }
}
