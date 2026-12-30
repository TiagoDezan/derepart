package app.rutea.android.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.rutea.android.core.AppModel
import app.rutea.android.core.CompanyDto
import app.rutea.android.core.CompanyRole
import app.rutea.android.core.Day
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.progressText
import kotlinx.coroutines.launch

/** "Empresa" in Ajustes. Hidden until the server allows it, unless the person already belongs to one. */
@Composable
fun CompanySection(model: AppModel) {
    if (!model.fleetEnabled && model.companies.isEmpty()) return
    var open by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf(false) }
    var joined by remember { mutableStateOf<CompanyDto?>(null) }

    Section("Empresa") {
        model.companies.forEachIndexed { i, c ->
            if (i > 0) Divider()
            Item(c.name, leading = { Icon(Icons.Filled.Business, null, tint = R.softInk) }, trailing = { Text(c.role.label, style = ts(15, color = R.muted)) }) { open = c.id }
        }
        if (model.fleetEnabled) {
            if (model.companies.isNotEmpty()) Divider()
            Item(if (model.companies.isEmpty()) "Reparte en equipo" else "Crear o unirme a otra empresa", leading = { Icon(Icons.Filled.Groups, null, tint = R.softInk) }) { starting = true }
        }
    }
    // Once out of the company, its screens go away with it.
    model.companies.firstOrNull { it.id == open }?.let { c ->
        if (c.role.isManager) CompanyDayPage(remember(c.id) { CompanyModel(c.id, c, model) }) { open = null } else CompanyMePage(model, c) { open = null }
    }
    if (starting) CompanyIntroPage(model, onClose = { starting = false }) { joined = it; starting = false }
    joined?.let { ShareLocationPage(model, it) { joined = null } }
}

@Composable
private fun CompanyIntroPage(model: AppModel, onClose: () -> Unit, onJoined: (CompanyDto) -> Unit) {
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    CardPage("Empresa", onClose) {
        Hero(Icons.Filled.Business, "Reparte en equipo", "Crea las rutas del día, dáselas a tus repartidores y mira cómo van.")
        RowCard {
            InfoRow(Icons.Filled.Add, "Crear mi empresa", "Seré quien organiza las rutas", onClick = { naming = true }) { Chevron() }
            RowLine()
            InfoRow(Icons.Filled.Key, "Tengo un código", "Me ha invitado una empresa", onClick = { joining = true }) { Chevron() }
        }
        Footnote("Tus rutas personales siguen siendo solo tuyas. La empresa no las ve.")
    }
    if (naming) NameDialog("", "Crear", onDismiss = { naming = false }) { name ->
        scope.launch {
            try { model.backend.createCompany(name); model.loadCompanies(); onClose() } catch (e: Exception) { model.error = e.message }
        }
    }
    if (joining) JoinCompanyPage(model, onClose = { joining = false }, onJoined)
}

@Composable
private fun NameDialog(initial: String, action: String, onDismiss: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nombre de la empresa") },
        text = {
            OutlinedTextField(name, { name = it.take(80) }, singleLine = true, label = { Text("Nombre") }, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
        },
        confirmButton = { TextButton({ name.nilIfEmpty()?.let { onDismiss(); onName(it) } }, enabled = name.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun JoinCompanyPage(model: AppModel, onClose: () -> Unit, onJoined: (CompanyDto) -> Unit) {
    var code by remember { mutableStateOf("") }
    var joining by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val clean = code.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
    CardPage("Unirme a una empresa", onClose, bottom = {
        PrimaryButton("Unirme", enabled = clean.length == 8, loading = joining) {
            // In the model's scope: this screen goes away as soon as the company is there.
            model.scope.launch {
                joining = true
                try {
                    val c = model.backend.joinCompany(clean)
                    model.loadCompanies()
                    model.refresh()
                    onJoined(c)
                } catch (e: Exception) { model.error = e.message }
                joining = false
            }
        }
    }) {
        Hero(Icons.Filled.Key, "Escribe tu código", "Te lo da la persona que organiza las rutas.")
        OutlinedTextField(
            code, { if (it.length <= 12) code = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, shape = RoundedCornerShape(18.dp),
            textStyle = ts(28, FontWeight.Black, R.ink).copy(fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center),
            placeholder = { Text("K7MP 4RXA", Modifier.fillMaxWidth(), style = ts(28, FontWeight.Black, R.line).copy(fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)) },
            // Only shown in capitals: changing the text itself would fight with the keyboard and lose letters.
            visualTransformation = { TransformedText(AnnotatedString(it.text.map { c -> c.uppercaseChar() }.joinToString("")), OffsetMapping.Identity) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** Asks for the exact location, and for the notification that shows while it is in use. */
@Composable
private fun rememberLocationRequest(then: () -> Unit): () -> Unit {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { then() }
    val wanted = listOfNotNull(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null)
    return { ask.launch(wanted.toTypedArray()) }
}

/** Asked once, right after joining. The answer can be changed in the company's settings. */
@Composable
private fun ShareLocationPage(model: AppModel, company: CompanyDto, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val share = rememberLocationRequest { scope.launch { saving = true; if (model.setShareLocation(company.id, true)) onClose(); saving = false } }
    CardPage("", onClose, bottom = {
        PrimaryButton("Compartir en ruta", loading = saving) { share() }
        SecondaryButton("Ahora no", Modifier.fillMaxWidth(), height = 48.dp) { onClose() }
    }) {
        Hero(Icons.Filled.LocationOn, "¿Compartir tu ubicación con ${company.name}?", "Tu empresa verá dónde estás solo mientras haces una ruta suya, también con la pantalla apagada u otra app abierta. Al terminar, se borra.")
        RowCard {
            InfoRow(Icons.Filled.Check, "Solo en rutas de la empresa", "Nunca en tus rutas personales")
            RowLine()
            InfoRow(Icons.Filled.Person, "El cliente, solo cuando vas hacia él", "Si le mandas el enlace para seguir su entrega")
            RowLine()
            InfoRow(Icons.Filled.Check, "Sin historial", "Solo se guarda el último punto")
            RowLine()
            InfoRow(Icons.Filled.Check, "Tú decides", "Cámbialo cuando quieras en Ajustes")
        }
    }
}

/** What one person decides about their company: the location, and leaving. The owner also renames or deletes it. */
@Composable
fun CompanyMePage(model: AppModel, company: CompanyDto, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val c = model.companies.firstOrNull { it.id == company.id } ?: company
    val owner = c.role == CompanyRole.OWNER
    var leaving by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { blocked = !model.location.fine; onPauseOrDispose {} }
    val share = rememberLocationRequest { blocked = !model.location.fine; scope.launch { model.setShareLocation(c.id, true) } }

    CardPage(c.name, onClose) {
        RowCard {
            InfoRow(Icons.Filled.Business, c.name, "Tu papel: ${c.role.label}", onClick = if (owner) ({ renaming = true }) else null) { if (owner) Change() }
        }
        c.plan?.takeIf { owner }?.let { p ->
            RowCard {
                InfoRow(Icons.Filled.CreditCard, "Plan Rutea Empresas", if (p.active) "${p.drivers} de ${p.maxDrivers} repartidores" else "Sin plan activo", onClick = { choosing = true }) { Chevron() }
            }
        }
        RowCard {
            Column(Modifier.toggleable(c.shareLocation, role = Role.Switch) { on -> if (on) share() else scope.launch { model.setShareLocation(c.id, false) } }) {
                InfoRow(Icons.Filled.LocationOn, "Compartir mi ubicación", "Solo durante sus rutas") {
                    Switch(c.shareLocation, null, colors = SwitchDefaults.colors(checkedTrackColor = R.primary, checkedThumbColor = R.onPrimary))
                }
            }
            if (c.shareLocation && blocked) {
                RowLine()
                Item("Permite la ubicación exacta", color = R.warnInk) { openAppSettings(context) }
            }
        }
        if (c.shareLocation) Footnote("Te ven tus gestores y, si le mandas el enlace, el cliente de la siguiente parada mientras vas hacia él.")
        if (!owner) Footnote("Si sales de la empresa, las rutas que no hayas empezado vuelven a ella.")
        RowCard { ActionRow(if (owner) "Eliminar empresa" else "Salir de la empresa", R.danger) { leaving = true } }
    }
    if (choosing) CompanyPlanPage(model, c.id) { choosing = false }
    if (renaming) NameDialog(c.name, "Guardar", onDismiss = { renaming = false }) { name ->
        scope.launch { try { model.backend.renameCompany(c.id, name); model.loadCompanies() } catch (e: Exception) { model.error = e.message } }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text(if (owner) "¿Eliminar la empresa?" else "¿Salir de la empresa?") },
        text = { Text(if (owner) "Se borran todas sus rutas, también las de tus repartidores. No se pueden recuperar. La suscripción no se cancela sola: hazlo en Google Play o en la App Store." else "Para volver a entrar necesitarás otro código.") },
        confirmButton = {
            TextButton({
                leaving = false
                model.scope.launch {
                    try {
                        if (owner) model.backend.deleteCompany(c.id) else model.backend.removeMember(c.id, model.me?.user?.id ?: return@launch)
                        model.left(c.id)
                    } catch (e: Exception) { model.error = e.message }
                }
            }) { Text(if (owner) "Eliminar" else "Salir", color = R.danger) }
        },
        dismissButton = { TextButton({ leaving = false }) { Text("Cancelar") } },
    )
}

/** Under the route of the day: the other ones of the company, and the driver's own. */
@Composable
fun CompanyHoySection(model: AppModel) {
    if (model.companies.isEmpty()) return
    LaunchedEffect(model.route?.id) { model.loadCompanies() }
    if (model.assignedRoutes.isEmpty() && model.route?.company == null) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (model.assignedRoutes.isNotEmpty()) {
            SectionLabel(if (model.route?.company == null) "De tu empresa" else "También de tu empresa")
            RowCard {
                Rows(model.assignedRoutes) { r ->
                    InfoRow(Icons.Filled.CalendarMonth, r.name, listOfNotNull(Day.parse(r.scheduledOn)?.let { Day.label(it) }, r.progressText).joinToString(" · "), onClick = { model.scope.launch { model.switchRoute(r.id) } }) { Chevron() }
                }
            }
        }
        if (model.route?.company != null) {
            val own = model.ownOpenRoute
            SectionLabel("Tu propia ruta")
            RowCard {
                InfoRow(if (own == null) Icons.Filled.Add else Icons.Filled.Person, own?.name ?: "Crear una ruta personal", "La empresa no la ve", onClick = {
                    model.scope.launch { if (own != null) model.switchRoute(own.id) else model.newOwnRoute() }
                }) { Chevron() }
            }
        }
    }
}
