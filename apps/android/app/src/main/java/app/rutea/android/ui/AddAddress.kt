package app.rutea.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppModel
import app.rutea.android.core.GeocodeResponse
import app.rutea.android.core.LabelParser
import app.rutea.android.core.ParsedLabel
import app.rutea.android.core.RecognitionResult
import kotlinx.coroutines.launch

/** Type or paste an address, or the name of a shop or place, and confirm it (same confirmation as the scanner). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAddressSheet(model: AppModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<RecognitionResult?>(null) }
    var searching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    if (result == null) {
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = R.background) {
            Column(
                Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding().imePadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Añadir dirección", style = ts(20, FontWeight.Black, R.ink), modifier = Modifier.weight(1f))
                    TextButton(onDismiss) { Text("Cerrar", color = R.primary) }
                }
                Text("Escribe la dirección o el nombre de una tienda, restaurante o lugar. También puedes pegar la etiqueta entera.", style = ts(15, color = R.muted))
                SavedPlaceChips(model) { result = it.recognition() }
                TextField(
                    text, { text = it },
                    Modifier.fillMaxWidth().heightIn(min = 110.dp).focusRequester(focus).border(1.dp, R.line, RoundedCornerShape(16.dp)),
                    textStyle = ts(17, color = R.ink), shape = RoundedCornerShape(16.dp),
                    placeholder = { Text("C/ Real 40, 2ºB\n29130 Alhaurín de la Torre", color = R.muted) },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = R.surface, unfocusedContainerColor = R.surface,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = R.primary,
                    ),
                )
                // A pasted label (several lines) is not a search: it goes through the label reader.
                PlaceSuggestions(model, if (text.contains('\n')) "" else text) { p ->
                    val c = p.candidate()
                    result = RecognitionResult(
                        ParsedLabel(
                            recipientName = if (p.isBusiness) p.name else null, street = c.street, number = c.number,
                            postalCode = c.postalCode, city = c.city, province = c.province, country = c.country,
                        ),
                        confidence = 1.0, usedAi = false, aiSuggested = false, geocode = GeocodeResponse("ok", c, listOf(c)),
                    )
                }
                PrimaryButton("Buscar dirección", enabled = text.trim().length >= 5, loading = searching) {
                    scope.launch {
                        searching = true
                        result = try {
                            model.backend.recognize(text, 100.0, allowAi = false)
                        } catch (_: Exception) {
                            val (fields, conf) = LabelParser.parse(text)
                            RecognitionResult(fields, conf, usedAi = false, aiSuggested = false)
                        }
                        searching = false
                    }
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
    result?.let { r -> ConfirmAddressSheet(model, r, text) { result = null; onDismiss() } }
}
