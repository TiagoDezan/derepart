package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.DaySummary
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.DeliveryProof
import app.rutea.android.core.DeliveryStatus
import app.rutea.android.core.NamedRef
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.proves
import androidx.compose.material.icons.filled.AutoAwesome
import app.rutea.android.core.RouteDto
import app.rutea.android.core.RouteStatus
import java.io.File
import java.time.LocalDate

/** What was done on one day, with PDF and spreadsheet to send to the company. */
@Composable
fun DaySummaryPage(model: AppModel, day: LocalDate, onClose: () -> Unit) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf<DaySummary?>(null) }
    var incomplete by remember { mutableStateOf(false) }
    var proof by remember { mutableStateOf<DeliveryProof?>(null) }
    var proofRoute by remember { mutableStateOf<String?>(null) }
    /** Routes that are of a company. */
    var companies by remember { mutableStateOf(emptyMap<String, NamedRef>()) }
    var adding by remember { mutableStateOf<DeliveryDto?>(null) }
    val folder = remember { File(context.cacheDir, "shared") }

    LaunchedEffect(model.records.proofs.size) {
        model.flushOutbox()
        val found = mutableListOf<RouteDto>()
        try {
            model.backend.routes().filter { it.status != RouteStatus.DRAFT && DaySummary.dayOf(it.startedAt ?: it.createdAt) == day }.forEach { found += model.backend.route(it.id) }
            incomplete = false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            incomplete = true
        }
        // The route on screen may have marks the server hasn't received yet.
        model.route?.takeIf { DaySummary.dayOf(it.startedAt ?: it.createdAt) == day }?.let { mine ->
            val i = found.indexOfFirst { it.id == mine.id }
            if (i < 0) found += mine else if (model.pendingEvents.isNotEmpty()) found[i] = mine
        }
        companies = found.mapNotNull { r -> r.company?.let { r.id to it } }.toMap()
        summary = DaySummary(day, found.sortedBy { it.startedAt ?: it.createdAt }, model.records.proofs.toMap())
    }

    Page("Resumen del día", onClose) {
        val s = summary
        if (s == null) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(40.dp), color = R.primary)
            return@Page
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            item {
                Column(Modifier.padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.title, style = ts(20, FontWeight.Black, R.ink))
                    if (incomplete) Text("Sin conexión: puede faltar alguna ruta de este día.", style = ts(14, FontWeight.SemiBold, R.warnInk))
                    s.totals.chunked(3).forEach { part ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            part.forEach { (label, value) ->
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(R.surface).padding(12.dp)) {
                                    Text(value, style = ts(20, FontWeight.Black, R.ink), maxLines = 1)
                                    Text(label, style = ts(12, color = R.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton("PDF", Modifier.weight(1f), icon = if (model.store.isPro) Icons.Filled.Share else Icons.Filled.AutoAwesome, height = 48.dp) {
                            model.pro(PaywallReason.EXPORT) {
                            runCatching { s.pdf(folder) }.onSuccess { share(context, it, "application/pdf") }.onFailure { model.error = "No se ha podido crear el archivo. Comprueba que queda espacio en el móvil." }
                            }
                        }
                        SecondaryButton("Excel (CSV)", Modifier.weight(1f), height = 48.dp, icon = if (model.store.isPro) Icons.Filled.TableChart else Icons.Filled.AutoAwesome) {
                            model.pro(PaywallReason.EXPORT) {
                            runCatching { s.csv(folder) }.onSuccess { share(context, it, "text/csv") }.onFailure { model.error = "No se ha podido crear el archivo. Comprueba que queda espacio en el móvil." }
                            }
                        }
                    }
                }
            }
            items(s.rows, key = { it.delivery.id }) { r -> SummaryRow(r, onProof = { proof = it; proofRoute = r.delivery.routeId }, onAdd = { if (model.proves(companies[r.delivery.routeId])) adding = r.delivery else model.paywall = PaywallReason.PROOF }) }
            item { Spacer(Modifier.size(16.dp)) }
        }
    }
    proof?.let { ProofPage(model, it, if (model.records.proofs[it.id] == null) proofRoute else null) { proof = null } }
    adding?.let { ProofCapture(model, it, companies[it.routeId]) { adding = null } }
}

@Composable
private fun SummaryRow(r: DaySummary.Row, onProof: (DeliveryProof) -> Unit, onAdd: () -> Unit) {
    val d = r.delivery
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(R.surface).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(r.time, style = ts(13, FontWeight.SemiBold, R.muted), modifier = Modifier.width(46.dp))
        Column(Modifier.weight(1f)) {
            Text(d.recipientName ?: r.address, style = ts(15, FontWeight.SemiBold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (d.recipientName != null) Text(r.address, style = ts(13, color = R.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val color = when (d.status) { DeliveryStatus.FAILED -> R.danger; DeliveryStatus.DELIVERED -> R.success; else -> R.muted }
            Text(listOfNotNull(d.status.label, r.reason).joinToString(" · "), style = ts(13, FontWeight.SemiBold, color))
        }
        val p = r.proof
        when {
            p != null -> IconButton({ onProof(p) }) { Icon(Icons.Filled.Verified, "Ver comprobante", tint = R.primary) }
            d.status == DeliveryStatus.DELIVERED -> IconButton(onAdd) { Icon(Icons.Filled.PhotoCamera, "Añadir comprobante", tint = R.muted) }
            else -> Spacer(Modifier.size(12.dp))
        }
    }
}
