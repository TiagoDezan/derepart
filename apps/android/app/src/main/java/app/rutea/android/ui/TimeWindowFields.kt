package app.rutea.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rutea.android.core.TimeWindow
import java.util.Locale

/** "No antes de" and "Antes de": either one, or both for a slot. */
@Composable
fun TimeWindowFields(window: TimeWindow, onChange: (TimeWindow) -> Unit) {
    Column {
        Text("Franja horaria", style = ts(13, FontWeight.Bold, R.muted))
        TimeRow("No antes de", window.start, "09:00") { onChange(window.copy(start = it)) }
        TimeRow("Antes de", window.end, "14:00") { onChange(window.copy(end = it)) }
        if (!window.valid) Text("La hora final debe ser posterior a la inicial.", style = ts(13, color = R.warnInk))
    }
}

@Composable
private fun TimeRow(label: String, value: String?, initial: String, onChange: (String?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = ts(15, color = R.ink), modifier = Modifier.weight(1f))
        if (value != null) {
            Text(
                value, style = ts(16, FontWeight.SemiBold, R.ink),
                modifier = Modifier.padding(end = 12.dp).clip(RoundedCornerShape(10.dp)).background(R.surface2).clickable { picking = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        Switch(
            value != null, { onChange(if (it) initial else null) }, Modifier.semantics { contentDescription = label },
            colors = SwitchDefaults.colors(checkedTrackColor = R.primary, checkedThumbColor = R.onPrimary),
        )
    }
    if (picking && value != null) TimeDialog(label, value, onDismiss = { picking = false }, onPick = onChange)
}

/** "HH:mm" in and out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, value: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val (h, m) = value.split(":").map { it.toInt() }
    val state = rememberTimePickerState(h, m, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ onPick(String.format(Locale.ROOT, "%02d:%02d", state.hour, state.minute)); onDismiss() }) { Text("Vale") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
        title = { Text(title) },
        text = { TimeInput(state) },
    )
}
