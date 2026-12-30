package app.rutea.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rutea.android.BuildConfig
import app.rutea.android.core.AppModel
import app.rutea.android.core.LocalRecords
import app.rutea.android.core.NavApp
import app.rutea.android.core.RoutePresence
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.rutea.android.core.PaywallReason
import app.rutea.android.core.PlanLimits
import app.rutea.android.core.Store
import app.rutea.android.core.VehicleType
import kotlinx.coroutines.launch

@Composable
fun AjustesScreen(model: AppModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }
    val isPro = model.store.isPro
    var vehicle by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { model.loadCompanies() }
    LifecycleResumeEffect(Unit) { blocked = !model.location.fine || !RoutePresence.canNotify(context); onPauseOrDispose {} }

    Column(Modifier.fillMaxSize().background(R.background).statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text("Ajustes", style = ts(34, FontWeight.Black, R.ink), modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp))

        Section("Plan") {
            if (isPro) {
                Item(
                    "Rutea Pro activo", leading = { Icon(Icons.Filled.Verified, null, tint = R.softInk) }, color = R.softInk,
                )
                Divider()
                Item("Gestionar suscripción", color = R.primary) {
                    val uri = Uri.parse("https://play.google.com/store/account/subscriptions?sku=${Store.PRODUCT_ID}&package=${context.packageName}")
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                }
            } else {
                Item("Pásate a Rutea Pro", leading = { Icon(Icons.Filled.AutoAwesome, null, tint = R.primary) }, color = R.primary) {
                    model.paywall = PaywallReason.SETTINGS
                }
                Text(
                    "Plan gratuito: hasta ${PlanLimits.FREE_STOPS} paradas por ruta y perfil Equilibrado.",
                    style = ts(13, color = R.muted), modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp),
                )
            }
            Divider()
            Item("Restaurar compras", color = R.primary) { scope.launch { model.store.restore() } }
        }

        Section("Mi trabajo") {
            val type = model.vehicle?.type ?: VehicleType.CAR
            Item("Vehículo", leading = { Icon(type.icon, null, tint = R.softInk) }, trailing = { Text(type.label, style = ts(15, color = R.muted)) }) { vehicle = true }
            Divider()
            Item("Mis lugares", leading = { Icon(Icons.Filled.Bookmark, null, tint = R.softInk) }, trailing = { Text("${model.places.size}", style = ts(15, color = R.muted)) }) { places = true }
        }

        CompanySection(model)

        Section("Navegación") {
            Text("Abrir destinos con", style = ts(13, color = R.muted), modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp))
            listOf(NavApp.RUTEA, NavApp.GOOGLE, NavApp.WAZE, NavApp.GEO).forEachIndexed { i, app ->
                if (i > 0) Divider()
                Item(app.label, trailing = { if (model.navApp == app) Icon(Icons.Filled.Check, "Seleccionado", tint = R.primary) }) { model.chooseNavApp(app) }
            }
            Divider()
            SwitchItem("Avisarme al llegar", model.arrivalAlerts) { model.chooseArrivalAlerts(it) }
            if (model.arrivalAlerts && blocked) Item("Permite la ubicación exacta y las notificaciones", color = R.warnInk) { openAppSettings(context) }
            Text(
                "Durante la ruta, Rutea te avisa en cada parada para marcar la entrega, también con Waze o Maps abierto. Usa el GPS hasta que terminas.",
                style = ts(13, color = R.muted), modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp),
            )
        }

        Section("Entregas") {
            // Pro, or a company whose routes don't need it.
            val canProve = model.store.isPro || model.companies.isNotEmpty()
            SwitchItem("Pedir comprobante al entregar", model.askProof && canProve) { on -> if (on && !canProve) model.paywall = PaywallReason.PROOF else model.chooseAskProof(on) }
            if (model.records.proofs.isNotEmpty() || model.records.places.isNotEmpty()) {
                Divider()
                Item("Borrar comprobantes y notas de direcciones", color = R.danger) { confirmErase = true }
            }
            Text(
                (if (model.companies.isEmpty()) "" else "En las rutas de una empresa, ella recibe los comprobantes y todo el equipo ve las notas y los puntos de las puertas.\n") +
                    "Los comprobantes, las notas y los puntos exactos de tus rutas se guardan solo en este móvil. Los comprobantes se borran a los ${LocalRecords.PROOF_DAYS} días. Desde el aviso de llegada se entrega sin comprobante; puedes añadirlo después.",
                style = ts(13, color = R.muted), modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp),
            )
        }

        Section("Apariencia") {
            Row(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(12.dp)).background(R.surface2).padding(4.dp)) {
                listOf("system" to "Automático", "light" to "Claro", "dark" to "Oscuro").forEach { (v, label) ->
                    val on = model.appearance == v
                    Text(
                        label, style = ts(14, FontWeight.SemiBold, R.ink),
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (on) R.surface else Color.Transparent)
                            .clickable { model.chooseAppearance(v) }.padding(vertical = 9.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }

        Section("Privacidad") {
            Text(
                "La foto de la etiqueta se lee en el móvil y no se envía. La ubicación se usa para calcular la ruta, guiarte y avisarte al llegar, también con la pantalla apagada, solo mientras hay una ruta en curso." +
                    if (model.companies.isEmpty()) "" else " Tu empresa solo la ve si aceptas compartirla, mientras haces una ruta suya: se guarda el último punto y se borra al terminar.",
                style = ts(13, color = R.muted), modifier = Modifier.padding(14.dp),
            )
            Divider()
            Item("Política de privacidad", color = R.primary) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://studio.noobperdido.com/policies/rutea"))) }
            }
        }

        Section("Cuenta") {
            model.me?.let { me ->
                Item("Correo", trailing = { Text(me.user.email, style = ts(15, color = R.muted)) })
                Divider()
            }
            Item(if (model.session == AppModel.Session.DEMO) "Salir del modo demo" else "Cerrar sesión", color = R.primary) { model.signOut() }
            if (model.session == AppModel.Session.SIGNED_IN) {
                Divider()
                Item("Eliminar mi cuenta", color = R.danger) { confirmDelete = true }
            }
        }

        Section(null) {
            Item("Valorar y escribir una reseña", leading = { Icon(Icons.Filled.Star, null, tint = R.primary) }, color = R.primary) {
                fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                open("market://details?id=app.rutea.android").onFailure { open("https://play.google.com/store/apps/details?id=app.rutea.android") }
            }
            Divider()
            Item("Versión", trailing = { Text(BuildConfig.VERSION_NAME, style = ts(15, color = R.muted)) })
        }
        Spacer(Modifier.size(16.dp))
    }

    if (vehicle) VehiclePage(model) { vehicle = false }
    if (places) SavedPlacesPage(model) { places = false }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("¿Borrar todos los comprobantes y notas de direcciones?") }, text = { Text("No se pueden recuperar.") },
            confirmButton = { TextButton({ confirmErase = false; model.records.eraseAll() }) { Text("Borrar", color = R.danger) } },
            dismissButton = { TextButton({ confirmErase = false }) { Text("Cancelar") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar tu cuenta?") },
            text = { Text("Se borrarán tus rutas y datos. Esta acción no se puede deshacer. Si tienes Pro, cancela también la suscripción en Google Play.") },
            confirmButton = { TextButton({ confirmDelete = false; scope.launch { model.deleteAccount() } }) { Text("Eliminar", color = R.danger) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
fun Section(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) SectionLabel(title) else Spacer(Modifier.size(16.dp))
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(R.surface).border(1.dp, R.line, shape), content = content)
}

@Composable
fun SwitchItem(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = ts(16, FontWeight.Medium, R.ink), modifier = Modifier.weight(1f))
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = R.primary, checkedThumbColor = R.onPrimary))
    }
}

@Composable
fun Divider() = HorizontalDivider(Modifier.padding(start = 14.dp), color = R.line)

@Composable
fun Item(
    title: String,
    color: Color = R.ink,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leading?.invoke()
        Text(title, style = ts(16, FontWeight.Medium, color), modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}
