package app.rutea.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Rutea colors. Light = "Dirección A", dark = "Dirección B" (noche, alto contraste). Same values as iOS Theme.swift. */
data class RuteaColors(
    val background: Color,
    val surface: Color,
    val surface2: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val primary: Color,
    val onPrimary: Color,
    val soft: Color,
    val softInk: Color,
    val success: Color,
    val onSuccess: Color,
    val danger: Color,
    val dangerSoft: Color,
    val warnBg: Color,
    val warnInk: Color,
) {
    companion object {
        val mint = Color(0xFF3DDC97)
        val onMint = Color(0xFF05130C)
        val night = Color(0xFF0E1A1F)

        val light = RuteaColors(
            background = Color(0xFFF4F6F5), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFEEF1F0), ink = Color(0xFF0E1A1F),
            muted = Color(0xFF5A6670), line = Color(0xFFE3E8E6), primary = Color(0xFF0B7A55), onPrimary = Color.White,
            soft = Color(0xFFDDF7EB), softInk = Color(0xFF0B7A55), success = Color(0xFF12805C), onSuccess = Color.White,
            danger = Color(0xFFC42B1C), dangerSoft = Color.White, warnBg = Color(0xFFFEF3C7), warnInk = Color(0xFF92400E),
        )
        val dark = RuteaColors(
            background = Color(0xFF0A0F12), surface = Color(0xFF141B20), surface2 = Color(0xFF1B242A), ink = Color(0xFFF1F5F4),
            muted = Color(0xFF93A1A8), line = Color(0xFF222C33), primary = mint, onPrimary = onMint,
            soft = Color(0xFF12301F), softInk = mint, success = mint, onSuccess = onMint,
            danger = Color(0xFFFCA5A5), dangerSoft = Color(0xFF2A1414), warnBg = Color(0xFF3A2A06), warnInk = Color(0xFFFCD34D),
        )
    }
}

val LocalRutea = staticCompositionLocalOf { RuteaColors.light }
val R: RuteaColors @Composable get() = LocalRutea.current

@Composable
fun RuteaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) RuteaColors.dark else RuteaColors.light
    val scheme = if (dark) {
        darkColorScheme(primary = c.primary, onPrimary = c.onPrimary, background = c.background, surface = c.surface, onSurface = c.ink, onBackground = c.ink, surfaceVariant = c.surface2, outline = c.line, error = c.danger)
    } else {
        lightColorScheme(primary = c.primary, onPrimary = c.onPrimary, background = c.background, surface = c.surface, onSurface = c.ink, onBackground = c.ink, surfaceVariant = c.surface2, outline = c.line, error = c.danger)
    }
    CompositionLocalProvider(LocalRutea provides c) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

fun ts(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = Color.Unspecified) = TextStyle(fontSize = size.sp, fontWeight = weight, color = color)

/** Card container used across the app. */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(R.surface).border(1.dp, R.line, shape).padding(padding),
        content = content,
    )
}

@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    color: Color = R.primary,
    foreground: Color = R.onPrimary,
    height: Dp = 56.dp,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, label = "press")
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = height).scale(scale).clip(shape)
            .background(if (enabled) color else color.copy(alpha = 0.45f))
            .clickable(source, null, enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(22.dp), color = foreground, strokeWidth = 2.5.dp)
        } else {
            if (icon != null) { Icon(icon, null, tint = foreground, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, style = ts(17, FontWeight.Bold, foreground))
        }
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, height: Dp = 44.dp, icon: ImageVector? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.heightIn(min = height).clip(shape).background(R.surface).border(1.dp, R.line, shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = R.ink, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, style = ts(15, FontWeight.SemiBold, R.ink))
    }
}

@Composable
fun DangerOutlineButton(text: String, modifier: Modifier = Modifier, height: Dp = 56.dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.heightIn(min = height).clip(shape).background(R.dangerSoft).border(BorderStroke(2.dp, R.danger), shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = ts(17, FontWeight.Bold, R.danger)) }
}

@Composable
fun Pill(text: String, background: Color = R.surface2, foreground: Color = R.ink) {
    Text(
        text, style = ts(13, FontWeight.Bold, foreground),
        modifier = Modifier.clip(CircleShape).background(background).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
fun CircleIconButton(icon: ImageVector, label: String, size: Dp = 44.dp, background: Color = R.surface, tint: Color = R.ink, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(background).border(1.dp, R.line, CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp)) }
}

/** The Rutea mark: Derepart's pin with a parcel inside, on mint (same drawing as iOS AppMark). */
@Composable
fun AppMark(size: Dp = 64.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clip(RoundedCornerShape(size * 0.225f)).background(RuteaColors.mint)) {
        val inset = this.size.minDimension * 0.12f
        val s = (this.size.minDimension - 2 * inset) / 100f
        fun p(x: Float, y: Float) = Offset(inset + x * s, inset + y * s)
        val pin = Path().apply {
            p(50f, 8f).let { moveTo(it.x, it.y) }
            cubic(p(31f, 8f), p(17f, 22f), p(17f, 40f))
            cubic(p(17f, 63f), p(50f, 92f), p(50f, 92f))
            cubic(p(50f, 92f), p(83f, 63f), p(83f, 40f))
            cubic(p(83f, 22f), p(69f, 8f), p(50f, 8f))
            close()
        }
        drawPath(pin, RuteaColors.night)
        val box = Path().apply {
            listOf(p(35f, 32f), p(50f, 24.5f), p(65f, 32f), p(65f, 48f), p(50f, 55.5f), p(35f, 48f)).forEachIndexed { i, o ->
                if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y)
            }
            close()
        }
        drawPath(box, RuteaColors.mint)
    }
}

private fun Path.cubic(a: Offset, b: Offset, c: Offset) = cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)

@Composable
fun SectionLabel(text: String) = Text(text.uppercase(), style = ts(13, FontWeight.Bold, R.muted), modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp))
