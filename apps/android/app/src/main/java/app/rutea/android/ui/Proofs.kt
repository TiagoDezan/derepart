package app.rutea.android.ui

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.rutea.android.core.AppModel
import app.rutea.android.core.ClientEvent
import app.rutea.android.core.DeliveryDto
import app.rutea.android.core.DeliveryProof
import app.rutea.android.core.LocalRecords
import app.rutea.android.core.NamedRef
import app.rutea.android.core.ProofImage
import app.rutea.android.core.ProofSheet
import app.rutea.android.core.nilIfEmpty
import app.rutea.android.core.sendProofs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant

/** A page over the current one, with its title and a way out. */
@Composable
fun Page(title: String, onClose: () -> Unit, action: (@Composable () -> Unit)? = null, background: Color = R.background, dismissable: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onClose, DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = dismissable, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.Filled.Close, "Cerrar", onClick = onClose)
                Text(title, style = ts(18, FontWeight.Bold, R.ink), modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                action?.invoke()
            }
            content()
        }
    }
}

/** Hands a file over to the app the driver picks: mail, WhatsApp, Drive… */
fun share(context: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

fun openAppSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
}

/** Photo or signature of a delivery. From an open stop it also marks it as delivered. When it is of a company, it gets a copy. */
@Composable
fun ProofCapture(model: AppModel, d: DeliveryDto, company: NamedRef?, onClose: () -> Unit) {
    val context = LocalContext.current
    val open = d.status.isOpen
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var signature by remember { mutableStateOf<Bitmap?>(null) }
    var receivedBy by remember { mutableStateOf("") }
    var signing by remember { mutableStateOf(false) }
    var cameraDenied by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val shot = remember { File(context.cacheDir, "shared/photo.jpg") }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) photo = readPhoto(shot)
        shot.delete()
    }
    fun takePhoto() {
        shot.parentFile?.mkdirs()
        runCatching { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", shot)) }.onFailure { cameraDenied = true }
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> cameraDenied = !ok; if (ok) takePhoto() }

    fun save() {
        val address = listOf(d.line1, d.line2).filter { it.isNotEmpty() }.joinToString(", ")
        val now = Instant.now().toString()
        val proof = DeliveryProof(d.id, if (open) now else d.deliveredAt ?: now, if (open) null else now, address, d.recipientName, receivedBy.nilIfEmpty(), company = company?.name, sendTo = company?.let { d.routeId })
        if (!model.records.save(proof, photo, signature)) { failed = true; return }
        if (open) model.mark(d, ClientEvent.Kind.DELIVERY_COMPLETED)
        model.scope.launch { model.sendProofs() }
        onClose()
    }

    Page("Comprobante", onClose, background = R.surface, dismissable = photo == null && signature == null) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                d.recipientName?.let { Text(it, style = ts(20, FontWeight.Black, R.ink)) }
                Text(d.line1, style = ts(15, color = R.muted))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("Foto", Icons.Filled.PhotoCamera, photo, fill = true, Modifier.weight(1f)) {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) takePhoto() else askCamera.launch(Manifest.permission.CAMERA)
                }
                Tile("Firma", Icons.Filled.Draw, signature, fill = false, Modifier.weight(1f)) { signing = true }
            }
            if (cameraDenied) TextButton({ openAppSettings(context) }) { Text("Permite la cámara en los ajustes del móvil", style = ts(14, FontWeight.SemiBold, R.warnInk)) }
            Field("Recibido por (opcional)", receivedBy) { receivedBy = it }
            Text(
                if (company == null) "Se guarda en este móvil durante ${LocalRecords.PROOF_DAYS} días. No se envía a ningún sitio."
                else "Se guarda en este móvil y se envía a ${company.name}, que puede verlo durante ${LocalRecords.PROOF_DAYS} días.",
                style = ts(13, color = R.muted),
            )
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            PrimaryButton(
                if (open) "Guardar y marcar entregado" else "Guardar comprobante", enabled = photo != null || signature != null,
                color = R.success, foreground = R.onSuccess, onClick = ::save,
            )
            if (open) TextButton({ model.mark(d, ClientEvent.Kind.DELIVERY_COMPLETED); onClose() }, Modifier.heightIn(min = 48.dp)) {
                Text("Entregar sin comprobante", style = ts(15, FontWeight.SemiBold, R.primary))
            }
        }
    }
    if (signing) SignaturePad({ signing = false }) { signature = it; signing = false }
    if (failed) AlertDialog(
        onDismissRequest = { failed = false }, confirmButton = { TextButton({ failed = false }) { Text("Vale") } },
        title = { Text("No se ha podido guardar") }, text = { Text("Comprueba que queda espacio en el móvil.") },
    )
}

@Composable
private fun Tile(label: String, icon: ImageVector, image: Bitmap?, fill: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.height(150.dp).clip(shape).background(if (image != null && !fill) Color.White else R.surface2).border(1.dp, R.line, shape)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label; if (image != null) stateDescription = "Hecho" },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(image.asImageBitmap(), null, Modifier.fillMaxSize().padding(if (fill) 0.dp else 10.dp), contentScale = if (fill) ContentScale.Crop else ContentScale.Fit)
        } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, tint = R.primary, modifier = Modifier.size(32.dp))
            Text(label, style = ts(16, FontWeight.Bold, R.primary))
        }
    }
}

/** The camera writes its rotation apart and far more pixels than a proof needs. */
private fun readPhoto(file: File): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
    val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    val degrees = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
    }
    val scale = minOf(1f, 1600f / maxOf(b.width, b.height))
    Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(scale, scale); postRotate(degrees) }, true)
}.getOrNull()

/** Full screen, so the recipient only sees where to sign. */
@Composable
private fun SignaturePad(onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val lines = remember { mutableStateListOf<List<Offset>>() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    // A tap by mistake isn't a signature.
    val signed = lines.sumOf { it.size } > 8
    val shape = RoundedCornerShape(20.dp)

    fun render(): Bitmap {
        val full = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(full)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 10f; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        for (l in lines) canvas.drawPath(android.graphics.Path().apply { moveTo(l[0].x, l[0].y); l.forEach { lineTo(it.x, it.y) } }, paint)
        val all = lines.flatten()
        val left = (all.minOf { it.x } - 30).toInt().coerceIn(0, size.width - 1)
        val top = (all.minOf { it.y } - 30).toInt().coerceIn(0, size.height - 1)
        val right = (all.maxOf { it.x } + 30).toInt().coerceIn(left + 1, size.width)
        val bottom = (all.maxOf { it.y } + 30).toInt().coerceIn(top + 1, size.height)
        return Bitmap.createBitmap(full, left, top, right - left, bottom - top)
    }

    Dialog(onClose, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(R.background).safeDrawingPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Firma aquí con el dedo", style = ts(20, FontWeight.Black, R.ink))
            androidx.compose.foundation.Canvas(
                Modifier.weight(1f).fillMaxWidth().clip(shape).background(Color.White).border(2.dp, R.line, shape).onSizeChanged { size = it }
                    .semantics { contentDescription = "Espacio para firmar" }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            lines += listOf(down.position)
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                c.consume()
                                lines[lines.lastIndex] = lines.last() + c.historical.map { it.position } + c.position
                            }
                        }
                    },
            ) {
                for (l in lines) {
                    val p = Path().apply { moveTo(l[0].x, l[0].y); l.forEach { lineTo(it.x, it.y) } }
                    drawPath(p, Color.Black, style = Stroke(10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancelar", Modifier.weight(1f), height = 48.dp, onClick = onClose)
                SecondaryButton("Borrar", Modifier.weight(1f), height = 48.dp) { lines.clear() }
                PrimaryButton("Hecho", Modifier.weight(1f), height = 48.dp, enabled = signed) { onDone(render()) }
            }
        }
    }
}

/** The saved proof, ready to send to the recipient or the company. `routeId`: the images are in the company's copy and not on this phone. */
@Composable
fun ProofPage(model: AppModel, proof: DeliveryProof, routeId: String? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    // Paper: the same in light and dark, as it is what gets shared.
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(ProofSheet.render(proof, null, null)) }
    LaunchedEffect(proof.id, attempt) {
        loading = true; failed = false
        suspend fun image(kind: ProofImage) = model.backend.proofImage(routeId!!, proof.id, kind).let { BitmapFactory.decodeByteArray(it, 0, it.size) ?: error("not an image") }
        try {
            val photo = if (routeId == null) model.records.photo(proof) else if (proof.hasPhoto) image(ProofImage.PHOTO) else null
            val signature = if (routeId == null) model.records.signature(proof) else if (proof.hasSignature) image(ProofImage.SIGNATURE) else null
            sheet = ProofSheet.render(proof, photo, signature)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        loading = false
    }
    Page("Comprobante", onClose, action = {
        if (!loading && !failed) CircleIconButton(Icons.Filled.Share, "Compartir comprobante") {
            runCatching { ProofSheet.file(File(context.cacheDir, "shared"), proof, sheet) }.onSuccess { share(context, it, "image/jpeg") }
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(
                sheet.asImageBitmap(), listOfNotNull("Entrega realizada", proof.recipient, proof.address, proof.receivedBy?.let { "Recibido por $it" }).joinToString(", "),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.FillWidth,
            )
            if (loading) CircularProgressIndicator(Modifier.padding(20.dp), color = R.primary)
            if (failed) {
                Text("No hemos podido cargar las imágenes.", style = ts(15, color = R.muted))
                SecondaryButton("Reintentar", Modifier.fillMaxWidth(), height = 48.dp) { attempt++ }
            }
            if (model.records.proofs[proof.id]?.sendTo != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.CloudUpload, null, tint = R.muted, modifier = Modifier.size(18.dp))
                Text("Se enviará a tu empresa cuando haya conexión.", style = ts(14, color = R.muted))
            }
        }
        if (routeId == null) TextButton({ confirm = true }, Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) { Text("Borrar comprobante", style = ts(16, FontWeight.SemiBold, R.danger)) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("¿Borrar este comprobante?") }, text = { Text(if (proof.company != null && proof.sendTo == null) "Se borra de este móvil. Tu empresa conserva su copia." else "No se puede recuperar.") },
        confirmButton = { TextButton({ confirm = false; model.records.remove(proof.id); onClose() }) { Text("Borrar", color = R.danger) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } },
    )
}
