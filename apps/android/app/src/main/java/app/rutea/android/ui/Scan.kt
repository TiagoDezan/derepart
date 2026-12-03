package app.rutea.android.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.rutea.android.BuildConfig
import app.rutea.android.core.ApiError
import app.rutea.android.core.AppModel
import app.rutea.android.core.LabelParser
import app.rutea.android.core.RecognitionResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

/**
 * Label scanner (same flow as iOS): the camera stays open, point, tap the shutter, confirm, next.
 * Text is read on the phone with ML Kit; only the text goes to the server.
 */
@Composable
fun ScanScreen(model: AppModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }
    LaunchedEffect(Unit) { if (!hasCamera) askCamera.launch(Manifest.permission.CAMERA) }

    val reduceMotion = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    var liveText by remember { mutableStateOf("") }
    var torch by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var readOK by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RecognitionResult?>(null) }
    var rawText by remember { mutableStateOf("") }
    val recognizer = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    DisposableEffect(Unit) { onDispose { recognizer.close() } }
    val isPro = model.store.isPro
    val added = model.route?.deliveries?.size ?: 0

    BackHandler(result == null) { onClose() }
    // The paywall is shown by the root screen: close the camera first.
    LaunchedEffect(model.paywall) { if (model.paywall != null) onClose() }

    fun read(text: String, confidence: Double) {
        if (text.trim().length < 5) { model.error = ApiError("OCR_FAILED").message; return }
        scope.launch {
            reading = true
            rawText = text
            model.vibrate(15)
            // Keep the beam up for at least one sweep, so a fast answer doesn't just flicker.
            val minimum = async { delay(if (reduceMotion) 0 else 900) }
            val r = try {
                model.backend.recognize(text, confidence, allowAi = isPro)
            } catch (_: Exception) {
                // Offline: parse on the phone and let the driver confirm.
                val (fields, conf) = LabelParser.parse(text)
                RecognitionResult(fields, conf, usedAi = false, aiSuggested = false, warnings = listOf("Sin conexión: revisa la dirección."))
            }
            minimum.await()
            reading = false
            readOK = true
            model.vibrate(40)
            delay(if (reduceMotion) 150 else 450)
            readOK = false
            result = r
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val text = runCatching { recognizer.process(InputImage.fromFilePath(context, uri)).await() }.getOrNull()
            read(text?.text.orEmpty(), 85.0)
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0A0F12))) {
        if (hasCamera) {
            CameraPreview(torch) { liveText = it }
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Filled.PhotoCamera, null, tint = RuteaColors.mint, modifier = Modifier.size(54.dp))
                Text(
                    "Permite el acceso a la cámara o elige una foto de la etiqueta.",
                    style = ts(16, color = Color.White.copy(alpha = 0.8f)), textAlign = TextAlign.Center,
                )
            }
        }

        // Label frame.
        Box(Modifier.align(Alignment.Center).size(310.dp, 220.dp).border(3.dp, RuteaColors.mint, RoundedCornerShape(24.dp)))

        // Reading: a scan beam sweeps the frame, then a check confirms before the address sheet.
        if (reading) ReadingSweep(Modifier.align(Alignment.Center), reduceMotion)
        AnimatedVisibility(
            readOK, Modifier.align(Alignment.Center),
            enter = scaleIn(spring(Spring.DampingRatioMediumBouncy), initialScale = 0.4f) + fadeIn(), exit = fadeOut(),
        ) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.CheckCircle, "Leída", tint = RuteaColors.mint, modifier = Modifier.size(64.dp))
            }
        }
        AnimatedVisibility(reading, Modifier.align(Alignment.Center).offset(y = 145.dp), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Pulse(reduceMotion) { Icon(if (isPro) Icons.Filled.AutoAwesome else Icons.Filled.DocumentScanner, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                Spacer(Modifier.size(6.dp))
                Text(if (isPro) "Leyendo con IA…" else "Leyendo etiqueta…", style = ts(14, FontWeight.SemiBold, Color.White))
            }
        }

        // Top bar.
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            DarkCircle(Icons.Filled.Close, "Cerrar", onClick = onClose)
            Spacer(Modifier.weight(1f))
            Text(
                if (added == 0) "Apunta a la etiqueta" else "$added paradas en la ruta", style = ts(14, FontWeight.SemiBold, Color.White),
                modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 10.dp),
            )
            Spacer(Modifier.weight(1f))
            if (hasCamera) DarkCircle(if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff, "Linterna") { torch = !torch } else Spacer(Modifier.size(44.dp))
        }

        // Bottom controls.
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (BuildConfig.DEBUG) {
                Text(
                    "Usar etiqueta de ejemplo", style = ts(15, color = RuteaColors.mint),
                    modifier = Modifier.clip(CircleShape).clickable {
                        read("DESTINATARIO\nLucía Romero\nC/ Real 40, 2ºB\n29130 Alhaurín de la Torre (Málaga)\nTel 612 345 678", 90.0)
                    }.padding(12.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
                        .clickable(role = Role.Button, onClickLabel = "Elegir foto") { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.PhotoLibrary, "Elegir foto", tint = Color.White) }
                Spacer(Modifier.weight(1f))
                val canRead = hasCamera && liveText.isNotBlank() && !reading
                Box(
                    Modifier.size(90.dp).border(4.dp, RuteaColors.mint, CircleShape).padding(6.dp).clip(CircleShape).background(Color.White)
                        .alpha(if (canRead || reading) 1f else 0.85f)
                        .clickable(enabled = canRead, role = Role.Button, onClickLabel = "Leer etiqueta") { read(liveText, 85.0) },
                    contentAlignment = Alignment.Center,
                ) { if (reading) ShutterSpinner(reduceMotion) }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(64.dp, 52.dp).clip(CircleShape).background(RuteaColors.mint).clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Text("Listo", style = ts(16, FontWeight.Bold, RuteaColors.onMint)) }
            }
        }
    }

    result?.let { r -> ConfirmAddressSheet(model, r, rawText) { result = null } }
}

@Composable
private fun DarkCircle(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White) }
}

/** CameraX preview plus live ML Kit text reading (top to bottom, so the label reads in order). */
@Composable
private fun CameraPreview(torch: Boolean, onText: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val recognizer = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var lastRun by remember { mutableLongStateOf(0L) }

    LaunchedEffect(camera, torch) { camera?.cameraControl?.enableTorch(torch) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            recognizer.close()
            executor.shutdown()
        }
    }
    AndroidView(
        factory = { ctx ->
            val view = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                val provider = future.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(executor) { proxy ->
                    val img = proxy.image
                    val now = System.currentTimeMillis()
                    if (img == null || now - lastRun < 500) { proxy.close(); return@setAnalyzer }
                    lastRun = now
                    recognizer.process(InputImage.fromMediaImage(img, proxy.imageInfo.rotationDegrees))
                        .addOnSuccessListener { t ->
                            val lines = t.textBlocks.sortedBy { it.boundingBox?.top ?: 0 }.flatMap { b -> b.lines.map { it.text } }
                            onText(lines.joinToString("\n"))
                        }
                        .addOnCompleteListener { proxy.close() }
                }
                runCatching {
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Scan beam that sweeps up and down the label frame while it is being read. */
@Composable
private fun ReadingSweep(modifier: Modifier, reduceMotion: Boolean) {
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) t = withFrameMillis { it } - start
    }
    val phase = if (reduceMotion) 0.5f else ((sin(t / 1000.0 * 2 * PI / 1.4) + 1) / 2).toFloat()
    Canvas(modifier.size(310.dp, 220.dp)) {
        val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(24.dp.toPx()))) }
        clipPath(clip) {
            drawRect(RuteaColors.mint.copy(alpha = 0.10f))
            val y = 12.dp.toPx() + phase * (size.height - 24.dp.toPx())
            val glow = 40.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, RuteaColors.mint.copy(alpha = 0.35f), Color.Transparent), startY = y - glow, endY = y + glow),
                topLeft = Offset(0f, y - glow), size = Size(size.width, glow * 2),
            )
            drawLine(RuteaColors.mint, Offset(14.dp.toPx(), y), Offset(size.width - 14.dp.toPx(), y), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/** Spinning arc on the shutter while reading. */
@Composable
private fun ShutterSpinner(reduceMotion: Boolean) {
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) t = withFrameMillis { it } - start
    }
    val primary = R.primary
    Box(contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.DocumentScanner, null, tint = primary, modifier = Modifier.size(26.dp))
        Canvas(Modifier.size(66.dp).rotate(if (reduceMotion) 0f else (t % 900) / 900f * 360f)) {
            drawArc(primary, -90f, 100f, false, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun Pulse(reduceMotion: Boolean, content: @Composable () -> Unit) {
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) t = withFrameMillis { it } - start
    }
    Box(Modifier.alpha(if (reduceMotion) 1f else 0.55f + 0.45f * ((sin(t / 1000.0 * 2 * PI) + 1) / 2).toFloat())) { content() }
}
