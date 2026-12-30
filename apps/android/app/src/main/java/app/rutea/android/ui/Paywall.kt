package app.rutea.android.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.PlanLimits
import app.rutea.android.core.Store
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaywallSheet(model: AppModel, reason: PaywallReason, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = model.store
    val scope = rememberCoroutineScope()
    var yearly by remember { mutableStateOf(true) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selected = if (yearly) store.yearly else store.monthly

    LaunchedEffect(Unit) { if (store.plans.isEmpty()) store.load() }
    // Bought or restored: close.
    var wasPro by remember { mutableStateOf(store.isPro) }
    LaunchedEffect(store.isPro) { if (store.isPro && !wasPro) onDismiss(); wasPro = store.isPro }

    val badge = when (reason) {
        PaywallReason.STOPS -> "Tu ruta tiene más de ${PlanLimits.FREE_STOPS} paradas"
        PaywallReason.MODE -> "Perfil de ruta Pro"
        PaywallReason.AI -> "Lectura con IA"
        PaywallReason.RECALC -> "Recalcular a mitad de ruta"
        PaywallReason.HISTORY -> "Historial completo"
        PaywallReason.PROOF -> "Comprobante de entrega"
        PaywallReason.EXPORT -> "Resumen del día en PDF y Excel"
        PaywallReason.SETTINGS -> null
    }
    val headline = if (reason == PaywallReason.STOPS) "El plan gratuito llega a ${PlanLimits.FREE_STOPS}. Con Rutea Pro, sin límites." else "Reparte más con Rutea Pro."
    val trial = selected?.trialDays
    val cta = trial?.let { "Probar $it días gratis" } ?: "Suscribirme"
    val yearlyDetail = run {
        val y = store.yearly
        val m = store.monthly
        if (y == null || m == null) "1,67 € al mes · ahorra un 44 %" else {
            val perMonth = euros(y.priceMicros / 12)
            val save = 1 - y.priceMicros.toDouble() / (m.priceMicros * 12)
            "$perMonth al mes · ahorra un ${(save * 100).roundToInt()} %"
        }
    }
    val legal = run {
        val price = (selected?.price ?: if (yearly) "19,99 €" else "2,99 €") + if (yearly) " al año" else " al mes"
        val first = trial?.let { "Gratis durante $it días; después, $price" } ?: price.replaceFirstChar { it.uppercase() }
        "$first. Se renueva automáticamente. Cancela cuando quieras en Google Play."
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = R.surface, dragHandle = null) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row {
                Spacer(Modifier.weight(1f))
                CircleIconButton(Icons.Filled.Close, "Cerrar", background = R.surface2, onClick = onDismiss)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (badge != null) Pill(badge, R.soft, R.softInk)
                Text(headline, style = ts(30, FontWeight.Black, R.ink))
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Perk("Paradas ilimitadas", "Y tantas rutas al día como necesites")
                Perk("Comprobante de entrega", "Foto o firma del cliente, para compartir")
                Perk("Resumen del día en PDF y Excel", "Listo para enviar a tu empresa")
                Perk("Los tres perfiles de ruta", "Más rápida, más económica o equilibrada")
                Perk("IA para etiquetas difíciles", "Hasta 110 lecturas al día: etiquetas arrugadas, a mano o torcidas")
                Perk("Recalcular desde donde estás", "Paquetes nuevos a mitad de ruta")
                Perk("Historial y estadísticas completos", "Km, tiempo y combustible ahorrados")
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PlanRow("Anual", store.yearly?.price ?: "19,99 €", yearlyDetail, yearly) { yearly = true }
                PlanRow("Mensual", store.monthly?.price ?: "2,99 €", "Sin permanencia", !yearly) { yearly = false }
            }
            PrimaryButton(cta, enabled = selected != null, loading = store.purchasing, height = 58.dp) {
                val plan = selected ?: return@PrimaryButton
                (context as? Activity)?.let { store.purchase(it, plan, model.me?.user?.id) }
            }
            Text(legal, style = ts(12, color = R.muted), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) {
                Link("Restaurar compras") { scope.launch { store.restore() } }
                Link("Términos") { open(context, "https://play.google.com/about/play-terms/") }
                Link("Privacidad") { open(context, "https://studio.noobperdido.com/policies/rutea") }
            }
        }
    }
}

internal fun open(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun euros(micros: Long): String =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-ES")).apply { currency = Currency.getInstance("EUR") }.format(micros / 1_000_000.0)

@Composable
internal fun Link(text: String, onClick: () -> Unit) =
    Text(text, style = ts(13, color = R.muted), modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(6.dp))

@Composable
internal fun Perk(title: String, detail: String? = null) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(RuteaColors.mint), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, null, tint = RuteaColors.onMint, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.size(12.dp))
        Column {
            Text(title, style = ts(15, FontWeight.Bold, R.ink))
            if (detail != null) Text(detail, style = ts(13, color = R.muted))
        }
    }
}

@Composable
internal fun PlanRow(title: String, price: String, detail: String?, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (on) R.soft.copy(alpha = 0.5f) else R.surface)
            .border(if (on) 2.dp else 1.dp, if (on) R.primary else R.line, shape)
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(if (on) 7.dp else 2.dp, if (on) R.primary else R.muted, CircleShape))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = ts(16, FontWeight.Bold, R.ink))
            if (detail != null) Text(detail, style = ts(13, color = R.muted))
        }
        Text(price, style = ts(16, FontWeight.Black, R.ink))
    }
}
