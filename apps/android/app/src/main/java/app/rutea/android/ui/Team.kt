package app.rutea.android.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rutea.android.core.CompanyInviteDto
import app.rutea.android.core.CompanyMemberDto
import app.rutea.android.core.CompanyRole
import app.rutea.android.core.Day
import app.rutea.android.core.Fmt
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.RouteSummaryDto
import app.rutea.android.core.VehicleType
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.parcelsText
import app.rutea.android.core.progress
import app.rutea.android.core.progressText
import kotlinx.coroutines.launch

@Composable
fun TeamPage(fleet: CompanyModel, onClose: () -> Unit) {
    var inviting by remember { mutableStateOf(false) }
    var me by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf(false) }
    LaunchedEffect(inviting) { fleet.loadMembers(); fleet.app.loadCompanies() }
    val managers = fleet.members.filter { it.role != CompanyRole.DRIVER }.sortedWith(compareBy({ it.userId != fleet.myId }, { it.name }))

    CardPage("Equipo", onClose, bottom = { if (fleet.company.plan?.active != false) PrimaryButton("Invitar", icon = Icons.Filled.Add) { inviting = true } }) {
        CompanyPlanNotice(fleet.app, fleet.company, inviting = true)
        RowCard {
            Rows(managers) { m ->
                InfoRow(fleet.nameOf(m), m.role.label, { Avatar(m.name, fleet.color(m.userId)) }, onClick = { if (m.userId == fleet.myId) me = true else opened = m.userId }) { Chevron() }
            }
        }
        RowCard { InfoRow(Icons.Filled.BarChart, "Informe del equipo", "Entregas de cada uno, por semana o mes", onClick = { report = true }) { Chevron() } }
        if (fleet.drivers.isEmpty()) {
            Hero(Icons.Filled.Groups, "Invita a tus repartidores", "Cada uno entra con un código desde Ajustes > Empresa.")
        } else {
            SectionLabel("Repartidores")
            RowCard {
                Rows(fleet.drivers) { m ->
                    InfoRow(m.name, m.vehicle.name, { Avatar(m.name, fleet.color(m.userId)) }, onClick = { opened = m.userId }) {
                        m.vehicle.plate?.nilIfEmpty()?.let { Plate(it) }
                        Chevron()
                    }
                }
            }
            Footnote("Toca a un repartidor para ver su vehículo, su ruta y seguirlo en el mapa.")
        }
    }
    if (inviting) InvitePage(fleet) { inviting = false }
    if (report) TeamReportPage(fleet) { report = false }
    if (me) CompanyMePage(fleet.app, fleet.company) { me = false }
    opened?.let { DriverPage(fleet, it) { opened = null } }
}

@Composable
private fun InvitePage(fleet: CompanyModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var invites by remember { mutableStateOf(emptyList<CompanyInviteDto>()) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { fleet.quietly { invites = fleet.backend.invites(fleet.id) } }
    fun make(role: CompanyRole) {
        scope.launch { working = true; fleet.perform { invites = listOf(fleet.backend.invite(fleet.id, role)) + invites }; working = false }
    }

    CardPage("Invitar", onClose) {
        invites.forEach { i ->
            RowCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (i.role == CompanyRole.DRIVER) "Código para un repartidor" else "Código para un gestor", style = ts(13, color = R.muted))
                    SelectionContainer { Text(i.spaced, style = ts(32, FontWeight.Black, R.ink).copy(fontFamily = FontFamily.Monospace)) }
                    Text("Sirve una vez · caduca el ${Fmt.day(i.expiresAt)}", style = ts(13, color = R.muted))
                    SecondaryButton("Compartir código", Modifier.fillMaxWidth().padding(top = 6.dp), height = 48.dp, icon = Icons.Filled.Share) {
                        val text = "Únete a ${fleet.company.name} en Rutea. Abre Ajustes > Empresa > Tengo un código y escribe ${i.spaced}"
                        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }
                    }
                    TextButton({ scope.launch { if (fleet.perform { fleet.backend.revokeInvite(fleet.id, i.id) }) invites = invites - i } }) { Text("Anular", color = R.danger) }
                }
            }
        }
        val full = fleet.company.plan?.isFull == true
        PrimaryButton("Código para un repartidor", icon = Icons.Filled.Add, enabled = !full, loading = working) { make(CompanyRole.DRIVER) }
        if (full) Footnote("Tu plan ya está completo. Para invitar a otro repartidor, cambia de plan en Equipo.")
        if (fleet.company.role == CompanyRole.OWNER) {
            SecondaryButton("Código para un gestor", Modifier.fillMaxWidth(), height = 48.dp, icon = Icons.Filled.Add) { if (!working) make(CompanyRole.DISPATCHER) }
            Footnote("Un gestor crea y reparte rutas. Solo el dueño puede nombrar gestores.")
        }
    }
}

/** One person of the company: where they are, what they drive and today's route. */
@Composable
private fun DriverPage(fleet: CompanyModel, id: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var today by remember { mutableStateOf(emptyList<RouteSummaryDto>()) }
    var removing by remember { mutableStateOf(false) }
    var vehicle by remember { mutableStateOf(false) }
    var skills by remember { mutableStateOf(false) }
    var following by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<String?>(null) }
    Polling(20) {
        fleet.loadPositions()
        fleet.todayRoutes()?.let { all -> today = all.filter { it.driver?.id == id } }
    }
    val m = fleet.member(id) ?: return
    val active = today.firstOrNull { it.status == RouteStatus.IN_PROGRESS }
    val owner = fleet.company.role == CompanyRole.OWNER

    CardPage(m.name, onClose) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Avatar(m.name, fleet.color(id), 76.dp)
            Text(m.name, style = ts(24, FontWeight.Black, R.ink), modifier = Modifier.padding(top = 6.dp))
            Text(if (active == null) m.role.label else "${m.role.label} · En ruta", style = ts(16, color = R.muted))
        }
        // Following is possible while a route is on, if the driver agreed.
        when {
            !m.shareLocation -> { NoFollow("Ubicación desactivada"); Footnote("${m.name} no comparte su ubicación. Puede activarla en sus Ajustes.") }
            active != null -> {
                PrimaryButton("Seguir en el mapa", icon = Icons.Filled.LocationOn) { following = active.id }
                Footnote(fleet.positions.firstOrNull { it.driver.id == id }?.let { "Última posición ${Day.ago(it.time)}" } ?: "Todavía no ha llegado ninguna posición.")
            }
            else -> { NoFollow("Seguir en el mapa"); Footnote("Se puede seguir mientras hace una ruta de la empresa.") }
        }
        SectionLabel("Vehículo")
        RowCard {
            InfoRow(m.vehicle.type.icon, m.vehicle.name, listOfNotNull(m.vehicle.type.label.takeIf { it != m.vehicle.name }, m.vehicle.capacity?.let { "caben ${parcelsText(it)}" }).joinToString(" · ")) { m.vehicle.plate?.nilIfEmpty()?.let { Plate(it) } }
            RowLine()
            Item("Editar vehículo", color = R.primary, trailing = { Chevron() }) { vehicle = true }
        }
        SectionLabel("Competencias")
        RowCard { InfoRow(Icons.Filled.Build, m.skills.joinToString(", ").ifEmpty { "Ninguna" }, "Lo que algunas entregas necesitan", onClick = { skills = true }) { Chevron() } }
        SectionLabel("Ruta de hoy")
        RowCard {
            Rows(today) { r ->
                Column(Modifier.fillMaxWidth().clickable { opened = r.id }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { TwoLines(r.name, r.progressText, Modifier.weight(1f)); Chevron() }
                    ProgressLine(r.progress, fleet.color(id))
                }
            }
            if (today.isEmpty()) Text("Hoy no tiene ninguna ruta de la empresa.", style = ts(15, color = R.muted), modifier = Modifier.padding(14.dp))
        }
        if (m.role != CompanyRole.OWNER && (owner || m.role == CompanyRole.DRIVER)) RowCard {
            if (owner) {
                ActionRow(if (m.role == CompanyRole.DRIVER) "Hacer gestor" else "Dejar como repartidor") {
                    scope.launch { if (fleet.perform { fleet.backend.setRole(fleet.id, id, if (m.role == CompanyRole.DRIVER) CompanyRole.DISPATCHER else CompanyRole.DRIVER) }) fleet.loadMembers() }
                }
                RowLine()
            }
            ActionRow("Quitar de la empresa", R.danger) { removing = true }
        }
    }
    if (skills) MemberSkillsPage(fleet, m) { skills = false }
    if (vehicle) MemberVehiclePage(fleet, m) { vehicle = false }
    following?.let { FollowDriverPage(fleet, id, it) { following = null } }
    opened?.let { CompanyRoutePage(fleet, it) { opened = null } }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("¿Quitar de la empresa?") }, text = { Text("Las rutas que no haya empezado se quedan en la empresa, sin asignar.") },
        confirmButton = {
            TextButton({
                removing = false
                scope.launch { if (fleet.perform { fleet.backend.removeMember(fleet.id, id) }) { fleet.loadRoutes(); fleet.loadMembers(); onClose() } }
            }) { Text("Quitar", color = R.danger) }
        },
        dismissButton = { TextButton({ removing = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun NoFollow(text: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(R.surface2),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(Icons.Filled.LocationOff, null, tint = R.muted, modifier = Modifier.size(20.dp))
        Text(text, style = ts(17, FontWeight.Bold, R.muted))
    }
}

@Composable
private fun MemberVehiclePage(fleet: CompanyModel, m: CompanyMemberDto, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var v by remember { mutableStateOf(m.vehicle) }
    var saving by remember { mutableStateOf(false) }
    CardPage("Vehículo de ${m.name}", onClose, bottom = {
        PrimaryButton("Guardar", loading = saving) {
            scope.launch {
                saving = true
                if (fleet.perform { fleet.backend.setVehicle(fleet.id, m.userId, v) }) { fleet.loadMembers(); onClose() }
                saving = false
            }
        }
    }) {
        SectionLabel("Tipo")
        RowCard {
            Rows(VehicleType.entries.filter { it in fleet.app.vehicleTypes || it == m.vehicle.type }) { t ->
                Item(t.label, leading = { Icon(t.icon, null, tint = R.softInk) }, trailing = { if (v.type == t) Icon(Icons.Filled.Check, "Seleccionado", tint = R.primary) }) { v = v.copy(type = t) }
            }
        }
        RowCard { VehicleIdentityFields(v, capacity = true) { v = it } }
        Footnote("Lo pueden cambiar el gestor y el propio repartidor. Con una bici, la matrícula no hace falta.")
    }
}
