package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.rutea.android.core.ApiError
import app.rutea.android.core.AppModel
import app.rutea.android.core.CompanyDto
import app.rutea.android.core.CompanyMemberDto
import app.rutea.android.core.CompanyRole
import app.rutea.android.core.DriverPositionDto
import app.rutea.android.core.RouteDto
import app.rutea.android.core.RouteStatus
import app.rutea.android.core.RouteSummaryDto
import app.rutea.android.core.Skill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.LocalDate

/** What the screens of a manager share: the people, the routes of the day and where the drivers are (same as iOS CompanyModel). */
class CompanyModel(val id: String, private val first: CompanyDto, val app: AppModel) {
    val company: CompanyDto get() = app.companies.firstOrNull { it.id == id } ?: first
    var members by mutableStateOf<List<CompanyMemberDto>>(emptyList()); private set
    var routes by mutableStateOf<List<RouteSummaryDto>>(emptyList()); private set
    var positions by mutableStateOf<List<DriverPositionDto>>(emptyList()); private set
    /** Routes with their stops, for the maps. */
    var details by mutableStateOf<Map<String, RouteDto>>(emptyMap()); private set
    var day by mutableStateOf(LocalDate.now()); private set
    var loaded by mutableStateOf(false); private set

    val backend get() = app.backend
    val myId: String? get() = app.me?.user?.id
    val drivers: List<CompanyMemberDto> get() = members.filter { it.role == CompanyRole.DRIVER }
    /** Anyone of the company can drive, also who manages it. */
    val people: List<CompanyMemberDto> get() = drivers + members.filter { it.role != CompanyRole.DRIVER }
    fun member(id: String?) = members.firstOrNull { it.userId == id }
    fun nameOf(m: CompanyMemberDto) = if (m.userId == myId) "Tú" else m.name

    fun color(id: String?): Color {
        val i = members.map { it.userId }.sorted().indexOf(id)
        return if (i < 0) Color(0xFF5A6670) else PALETTE[i % PALETTE.size]
    }

    fun choose(d: LocalDate) { if (d != day) { routes = emptyList(); loaded = false; day = d } }

    suspend fun loadMembers() = quietly { members = backend.members(id); app.teamSkills = Skill.union(members.map { it.skills }) }

    suspend fun loadRoutes() = quietly {
        val wanted = day
        val fresh = backend.companyRoutes(id, wanted)
        if (wanted == day) { routes = fresh; loaded = true }
    }

    /** Today's routes, whatever day is on screen. */
    suspend fun todayRoutes(): List<RouteSummaryDto>? = runCatching { backend.companyRoutes(id, LocalDate.now()) }.getOrNull()

    suspend fun loadPositions() { runCatching { backend.positions(id) }.onSuccess { positions = it } }

    suspend fun loadDetails(ids: List<String>) { for (r in ids) runCatching { backend.route(r) }.onSuccess { details = details + (r to it) } }

    /** Without network the screen keeps what it had and tries again by itself. */
    suspend fun quietly(work: suspend () -> Unit) {
        try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { if ((e as? ApiError)?.code != "OFFLINE") app.error = e.message }
    }

    suspend fun perform(work: suspend () -> Unit): Boolean = try {
        work()
        true
    } catch (e: CancellationException) { throw e } catch (e: Exception) { app.error = e.message; false }

    companion object {
        private val PALETTE = listOf(0xFF0B7A55, 0xFFB45309, 0xFF1D4ED8, 0xFF7C3AED, 0xFFBE185D, 0xFF0E7490, 0xFF4D7C0F, 0xFF9F1239).map { Color(it) }
    }
}

/** Runs something now and every few seconds while the screen is in front. */
@Composable
fun Polling(seconds: Int, key: Any? = null, action: suspend () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, key) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { action(); delay(seconds * 1000L) } }
    }
}

@Composable
fun Avatar(name: String, color: Color, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), style = ts((size.value * 0.42f).toInt(), FontWeight.Bold, Color.White))
    }
}

@Composable
fun IconTile(icon: ImageVector, size: Dp = 38.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(R.soft), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = R.softInk, modifier = Modifier.size(size * 0.52f))
    }
}

/** Icon or avatar, two lines and something at the end; the look of the rows in Hoy. */
@Composable
fun InfoRow(
    title: String,
    detail: String? = null,
    lead: @Composable () -> Unit,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trail: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.5f).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        lead()
        Column(Modifier.weight(1f)) {
            Text(title, style = ts(15, FontWeight.Bold, R.ink))
            if (!detail.isNullOrEmpty()) Text(detail, style = ts(13, color = R.muted))
        }
        trail()
    }
}

@Composable
fun InfoRow(icon: ImageVector, title: String, detail: String? = null, enabled: Boolean = true, onClick: (() -> Unit)? = null, trail: @Composable () -> Unit = {}) =
    InfoRow(title, detail, { IconTile(icon) }, enabled, onClick, trail)

@Composable
fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = R.muted)

@Composable
fun Change() = Text("Cambiar", style = ts(14, FontWeight.Bold, R.primary))

/** Rows with lines between them, in one card. */
@Composable
fun RowCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(R.surface).border(1.dp, R.line, shape), content = content)
}

/** One row for each, with lines between them. */
@Composable
fun <T> Rows(items: List<T>, row: @Composable (T) -> Unit) = items.forEachIndexed { i, x ->
    if (i > 0) RowLine()
    row(x)
}

@Composable
fun RowLine() = HorizontalDivider(color = R.line)

/** A whole row that is one action. */
@Composable
fun ActionRow(text: String, color: Color = R.primary, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Text(text, style = ts(16, FontWeight.Bold, color)) }
}

@Composable
fun Footnote(text: String, color: Color = R.muted) = Text(text, style = ts(13, color = color), modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp))

@Composable
fun Plate(text: String) = Text(
    text, style = ts(13, FontWeight.Bold, R.ink), maxLines = 1,
    modifier = Modifier.border(1.5.dp, R.ink, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp).clearAndSetSemantics { contentDescription = "Matrícula $text" },
)

@Composable
fun ProgressLine(value: Float, color: Color = R.primary) {
    Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(R.surface2)) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }
}

@Composable
fun RouteStatePill(r: RouteSummaryDto) = when {
    r.driver == null && r.status != RouteStatus.COMPLETED -> Pill("Sin asignar", R.warnBg, R.warnInk)
    r.status == RouteStatus.IN_PROGRESS -> Pill("En ruta", R.soft, R.softInk)
    r.status == RouteStatus.PLANNED -> Pill("Lista")
    else -> Pill(r.status.label)
}

/** Page with cards that scroll and, below, the main action. */
@Composable
fun CardPage(title: String, onClose: () -> Unit, action: (@Composable () -> Unit)? = null, bottom: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Page(title, onClose, action) {
        Column(
            Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
        if (bottom != null) Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom)
    }
}

/** Big icon, title and one sentence. */
@Composable
fun Hero(icon: ImageVector, title: String, text: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IconTile(icon, 72.dp)
        Text(title, style = ts(24, FontWeight.Black, R.ink), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        Text(text, style = ts(16, color = R.muted), textAlign = TextAlign.Center)
    }
}

/** Name of a route or a person over a second line, for rows with more below. */
@Composable
fun TwoLines(title: String, detail: String?, modifier: Modifier = Modifier) = Column(modifier) {
    Text(title, style = ts(15, FontWeight.Bold, R.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (detail != null) Text(detail, style = ts(13, color = R.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
}
