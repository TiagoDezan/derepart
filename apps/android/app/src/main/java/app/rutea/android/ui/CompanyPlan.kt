package app.rutea.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.CompanyDto
import app.rutea.android.core.CompanyPlan
import app.rutea.android.core.CompanyRole
import app.rutea.android.core.Store
import kotlinx.coroutines.launch

/** What a manager has to know about the plan before going on; nothing while it covers everyone (same as iOS). */
@Composable
fun CompanyPlanNotice(model: AppModel, company: CompanyDto, inviting: Boolean = false) {
    val p = company.plan ?: return
    val owner = company.role == CompanyRole.OWNER
    var choosing by remember { mutableStateOf(false) }
    val text = when {
        !p.active && owner -> "Elige un plan para tu empresa" to "Para invitar a repartidores y crear rutas"
        !p.active -> "La empresa no tiene un plan activo" to "El dueño puede elegirlo en Ajustes > Empresa"
        p.isOver -> "Hay más repartidores que en el plan" to "${p.drivers} repartidores y el plan llega a ${p.maxDrivers}. Cambia de plan o quita a alguno para crear rutas."
        p.isFull && inviting -> "Plan completo" to "${p.drivers} de ${p.maxDrivers} repartidores"
        else -> null
    }
    if (text != null) RowCard {
        InfoRow(Icons.Filled.CreditCard, text.first, text.second, onClick = if (owner) ({ choosing = true }) else null) { if (owner) Chevron() }
    }
    if (choosing) CompanyPlanPage(model, company.id) { choosing = false }
}

/** The two sizes of Rutea Empresas, by month or by year. Bigger fleets write to us. */
@Composable
fun CompanyPlanPage(model: AppModel, companyId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = model.store
    val plan = model.companies.firstOrNull { it.id == companyId }?.plan ?: CompanyPlan()
    var size by remember { mutableIntStateOf(if (plan.active) maxOf(plan.maxDrivers, 5) else if (plan.drivers > 5) 15 else 5) }
    var yearly by remember { mutableStateOf(false) }
    var activating by remember { mutableStateOf(false) }
    /** The purchases had been read this many times when the person pressed buy. */
    var bought by remember { mutableStateOf<Int?>(null) }
    // Paid on the other phone system: buying here too would be paying twice.
    val elsewhere = plan.active && plan.store == "apple"
    val selected = store.company(size, yearly)

    /** The store has answered; the plan counts once the server has checked it. */
    suspend fun activate(failure: String) {
        activating = true
        model.loadCompanies()
        activating = false
        if (model.companies.firstOrNull { it.id == companyId }?.plan?.active == true) onClose() else model.error = failure
    }
    LaunchedEffect(Unit) { if (store.company(5, false) == null) store.load() }
    LaunchedEffect(store.answers) {
        if (bought?.let { store.answers > it } == true) {
            bought = null
            activate("La compra está hecha, pero aún no hemos podido activarla. Espera un momento y toca Restaurar compras.")
        }
    }

    CardPage("Rutea Empresas", onClose) {
        Text("Todo tu equipo, desde tu móvil.", style = ts(28, FontWeight.Black, R.ink), modifier = Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Perk("Crea las rutas y repártelas en un toque")
            Perk("Mira en el mapa a quien va en ruta")
            Perk("Tus repartidores no pagan nada")
        }
        if (plan.active) Text("Ahora: ${plan.drivers} de ${plan.maxDrivers} repartidores", style = ts(15, FontWeight.Bold, R.primary), modifier = Modifier.fillMaxWidth())
        if (elsewhere) {
            Text("Tu plan se compró en la App Store. Cámbialo o cancélalo allí, desde un iPhone.", style = ts(15, color = R.muted), modifier = Modifier.fillMaxWidth())
        } else {
            val trial = if (plan.active) null else if (selected == null) 14 else selected.trialDays
            val price = (selected?.price ?: fallback(size, yearly)) + if (yearly) " al año" else " al mes"
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(R.surface2).padding(4.dp)) {
                listOf("Al mes" to false, "Al año · 2 meses gratis" to true).forEach { (text, y) ->
                    Segment(yearly == y, Modifier.weight(1f), { yearly = y }) { Text(text, style = ts(14, FontWeight.SemiBold, R.ink), maxLines = 1) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Store.COMPANY_SIZES.forEach { n ->
                    PlanRow("Hasta $n repartidores", store.company(n, yearly)?.price ?: fallback(n, yearly), if (n < plan.drivers) "Ahora tienes ${plan.drivers}" else null, n == size) { size = n }
                }
            }
            val cta = if (trial != null) "Probar $trial días gratis" else if (plan.active) "Cambiar de plan" else "Suscribirme"
            PrimaryButton(cta, enabled = selected != null, loading = store.purchasing || activating, height = 58.dp) {
                // The server only takes a purchase that carries this account.
                val me = model.me?.user?.id
                val activity = context.activity()
                if (selected != null && me != null && activity != null) { bought = store.answers; store.purchase(activity, selected, me) }
            }
            val first = trial?.let { "Gratis durante $it días; después, $price" } ?: price
            Text("$first. Se renueva automáticamente. Cancela cuando quieras en Google Play.", style = ts(12, color = R.muted), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) {
                Link("Restaurar compras") { scope.launch { store.restore(company = true); activate("No hay compras que restaurar en esta cuenta.") } }
                Link("Términos") { open(context, "https://play.google.com/about/play-terms/") }
                Link("Privacidad") { open(context, "https://studio.noobperdido.com/policies/rutea") }
            }
        }
        RowCard {
            InfoRow(Icons.Filled.Email, "¿Más de 15 repartidores?", "Escríbenos y te preparamos un precio", onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:studio@noobperdido.com?subject=Rutea%20Empresas"))) }
            }) { Chevron() }
        }
    }
}

private fun fallback(size: Int, yearly: Boolean) = if (size == 5) (if (yearly) "299,99 €" else "29,99 €") else (if (yearly) "699,99 €" else "69,99 €")

/** Inside a dialog the context is wrapped. */
private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}
