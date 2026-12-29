package app.rutea.android.ui

import app.rutea.android.core.SupabaseAuth
import app.rutea.android.core.ApiError
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import android.net.Uri
import android.content.Intent
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.rutea.android.core.AppLink
import app.rutea.android.core.AppModel
import app.rutea.android.core.RouteStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

enum class Tab { HOY, RUTAS, RESUMEN, AJUSTES }
enum class HoyRoute { PLAN, DRIVE }

@Composable
fun RootScreen(model: AppModel, showSplash: Boolean) {
    var splash by remember { mutableStateOf(showSplash) }
    LaunchedEffect(splash) { model.splashing = splash }
    LaunchedEffect(model.paywall) { if (model.paywall != null) model.paywallShown() }
    Box(Modifier.fillMaxSize().background(R.background)) {
        when (model.session) {
            AppModel.Session.SIGNED_OUT -> WelcomeScreen(model)
            else -> MainScreen(model)
        }
        AnimatedVisibility(splash, enter = fadeIn(), exit = fadeOut(tween(350))) {
            SplashScreen { splash = false }
        }
    }
    model.paywall?.let { reason -> PaywallSheet(model, reason) { model.paywall = null } }
    model.error?.let { msg ->
        AlertDialog(
            onDismissRequest = { model.error = null },
            confirmButton = { TextButton({ model.error = null }) { Text("Vale") } },
            title = { Text("Aviso") }, text = { Text(msg) },
        )
    }
    model.store.lastError?.let { msg ->
        AlertDialog(
            onDismissRequest = { model.store.lastError = null },
            confirmButton = { TextButton({ model.store.lastError = null }) { Text("Vale") } },
            title = { Text("Aviso") }, text = { Text(msg) },
        )
    }
}

@Composable
fun MainScreen(model: AppModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOY) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    val path = remember { mutableStateListOf<HoyRoute>() }
    val activity = LocalContext.current as Activity

    // The menu and the rotation follow the navigation path: plan and driving hide the menu,
    // only driving mode can turn to landscape (phone on a dashboard mount).
    val hideTabBar = tab == Tab.HOY && path.isNotEmpty()
    val driving = tab == Tab.HOY && path.lastOrNull() == HoyRoute.DRIVE && !scanning
    LaunchedEffect(driving) {
        activity.requestedOrientation = if (driving) ActivityInfo.SCREEN_ORIENTATION_USER else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    // From the widget or a notification.
    LaunchedEffect(model.link) {
        val link = model.link ?: return@LaunchedEffect
        if (link == AppLink.SCAN) scanning = true else {
            scanning = false
            tab = Tab.HOY
            withTimeoutOrNull(5_000) { while (model.route == null) delay(100) }  // the app may be just opening
            val r = model.route
            path.clear()
            if (r?.status == RouteStatus.IN_PROGRESS) path += HoyRoute.DRIVE else if (r != null && r.deliveries.isNotEmpty() && r.status != RouteStatus.COMPLETED) path += HoyRoute.PLAN
            if (link == AppLink.NAVIGATE && r?.status == RouteStatus.IN_PROGRESS) r.current?.let { model.navigate(activity, it) }
        }
        model.link = null
    }
    BackHandler(path.isNotEmpty() && !scanning) { path.removeAt(path.lastIndex) }
    BackHandler(tab != Tab.HOY && path.isEmpty()) { tab = Tab.HOY }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (hideTabBar) Modifier else Modifier.navigationBarsPadding().padding(bottom = 92.dp))) {
            when (tab) {
                Tab.HOY -> HoyScreen(model, path, covered = scanning, openScanner = { scanning = true })
                Tab.RUTAS -> RutasScreen(model)
                Tab.RESUMEN -> ResumenScreen(model)
                Tab.AJUSTES -> AjustesScreen(model)
            }
        }
        AnimatedVisibility(
            !hideTabBar, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
        ) {
            FloatingTabBar(tab, onTab = { tab = it }, onScan = { scanning = true })
        }
        AnimatedVisibility(scanning, enter = fadeIn(), exit = fadeOut()) {
            ScanScreen(model, onClose = { scanning = false })
        }
    }
}

/** Floating menu with the scanner as the central action. */
@Composable
private fun FloatingTabBar(tab: Tab, onTab: (Tab) -> Unit, onScan: () -> Unit) {
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 6.dp).height(86.dp)) {
        // Border and shadow live behind the raised scan button, so the button is drawn above them.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(68.dp)
                .shadow(16.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.12f))
                .clip(CircleShape).background(R.surface).border(1.dp, R.line, CircleShape),
        )
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
            TabItem(Tab.HOY, "Hoy", Icons.Filled.Home, tab, onTab)
            TabItem(Tab.RUTAS, "Rutas", Icons.AutoMirrored.Filled.List, tab, onTab)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.offset(y = (-18).dp).size(62.dp)
                        .shadow(10.dp, CircleShape, ambientColor = RuteaColors.mint, spotColor = RuteaColors.mint)
                        .clip(CircleShape).background(RuteaColors.mint).border(4.dp, R.background, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Escanear etiquetas", onClick = onScan),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.CenterFocusWeak, "Escanear etiquetas", tint = RuteaColors.onMint, modifier = Modifier.size(28.dp)) }
            }
            TabItem(Tab.RESUMEN, "Resumen", Icons.Filled.ShowChart, tab, onTab)
            TabItem(Tab.AJUSTES, "Ajustes", Icons.Filled.Settings, tab, onTab)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabItem(t: Tab, label: String, icon: ImageVector, current: Tab, onTab: (Tab) -> Unit) {
    val color = if (current == t) R.primary else R.muted
    Column(
        Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(30.dp)).semantics { selected = current == t }
            .clickable(role = Role.Tab) { onTab(t) },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = ts(11, FontWeight.Bold, color))
    }
}

private enum class AuthStep { INTRO, LOGIN, SIGNUP, VERIFY, FORGOT, RESET }

@Composable
fun WelcomeScreen(model: AppModel) {
    var step by rememberSaveable { mutableStateOf(AuthStep.INTRO) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val auth = model.api.auth
    val mail = email.trim().lowercase()
    val validMail = mail.contains("@") && mail.contains(".") && mail.length >= 5
    val context = LocalContext.current

    fun go(s: AuthStep) { info = null; if (s != AuthStep.RESET) code = ""; step = s }
    fun run(work: suspend () -> Unit) {
        scope.launch {
            working = true; info = null
            try {
                work()
            } catch (e: ApiError) {
                if (e.code == "EMAIL_NOT_CONFIRMED") {
                    runCatching { auth.resendSignupCode(mail) }
                    code = ""; step = AuthStep.VERIFY
                } else model.error = e.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                model.error = e.message
            } finally {
                working = false
            }
        }
    }
    BackHandler(step != AuthStep.INTRO) { go(AuthStep.INTRO) }

    Column(
        Modifier.fillMaxSize().background(R.background).statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        AppMark(88.dp)
        if (step == AuthStep.INTRO) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Fotografía las etiquetas.\nRutea calcula el mejor orden.", style = ts(32, FontWeight.Black, R.ink))
                Text("Para repartidores: lee las direcciones con la cámara, ordena las paradas y te lleva con Google Maps o Waze.", style = ts(17, color = R.muted))
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Feature(Icons.Filled.CenterFocusWeak, "Escanea etiquetas seguidas", "La lectura se hace en el móvil.")
                Feature(Icons.Filled.Route, "La mejor ruta de verdad", "Prioridades, horarios y tres perfiles.")
                Feature(Icons.Filled.WifiOff, "Funciona sin conexión", "Las entregas se envían cuando vuelve la red.")
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryButton("Crear cuenta gratis") { go(AuthStep.SIGNUP) }
                SecondaryButton("Ya tengo cuenta", Modifier.fillMaxWidth(), height = 52.dp) { go(AuthStep.LOGIN) }
                AuthLink("Probar sin cuenta") { model.startDemo() }
            }
        } else {
            val (title, subtitle) = when (step) {
                AuthStep.LOGIN -> "Entrar" to null
                AuthStep.SIGNUP -> "Crea tu cuenta" to "Gratis hasta 10 paradas por ruta."
                AuthStep.VERIFY -> "Revisa tu correo" to "Escribe el código que te hemos enviado a $mail."
                AuthStep.FORGOT -> "Recuperar contraseña" to "Te enviaremos un código a tu correo."
                AuthStep.RESET -> "Nueva contraseña" to "Escribe el código que te hemos enviado a $mail."
                AuthStep.INTRO -> "" to null
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = ts(28, FontWeight.Black, R.ink))
                subtitle?.let { Text(it, style = ts(15, color = R.muted)) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val emailField = @Composable { AuthField(email, { email = it }, "Correo electrónico", KeyboardType.Email) }
                val codeField = @Composable { AuthField(code, { v -> code = v.filter { it.isDigit() }.take(10) }, "Código", KeyboardType.NumberPassword) }
                val busy = working || model.busy
                when (step) {
                    AuthStep.LOGIN -> {
                        emailField()
                        AuthField(password, { password = it }, "Contraseña", KeyboardType.Password, secret = true)
                        PrimaryButton("Entrar", enabled = validMail && password.isNotEmpty(), loading = busy) {
                            run { auth.signIn(mail, password); model.didSignIn() }
                        }
                        AuthLink("He olvidado la contraseña") { go(AuthStep.FORGOT) }
                        AuthLink("Crear cuenta") { go(AuthStep.SIGNUP) }
                    }
                    AuthStep.SIGNUP -> {
                        AuthField(name, { name = it }, "Nombre", KeyboardType.Text, words = true)
                        emailField()
                        AuthField(password, { password = it }, "Contraseña (mín. 8 caracteres)", KeyboardType.Password, secret = true)
                        PrimaryButton("Crear cuenta", enabled = name.isNotBlank() && validMail && password.length >= 8, loading = busy) {
                            run { if (auth.signUp(name.trim(), mail, password)) model.didSignIn() else { code = ""; step = AuthStep.VERIFY } }
                        }
                        Text(
                            "Al crear la cuenta aceptas la política de privacidad.", style = ts(12, color = R.muted),
                            modifier = Modifier.clickable {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://studio.noobperdido.com/policies/rutea"))) }
                            },
                        )
                        AuthLink("Ya tengo cuenta") { go(AuthStep.LOGIN) }
                    }
                    AuthStep.VERIFY -> {
                        codeField()
                        PrimaryButton("Confirmar", enabled = code.length >= 6, loading = busy) {
                            run { auth.verify(mail, code, SupabaseAuth.OtpType.SIGNUP); model.didSignIn() }
                        }
                        AuthLink("Reenviar el código") { run { auth.resendSignupCode(mail); info = "Te hemos enviado un código nuevo." } }
                    }
                    AuthStep.FORGOT -> {
                        emailField()
                        PrimaryButton("Enviar código", enabled = validMail, loading = busy) {
                            run { auth.sendRecoveryCode(mail); code = ""; password = ""; step = AuthStep.RESET }
                        }
                    }
                    AuthStep.RESET -> {
                        codeField()
                        AuthField(password, { password = it }, "Nueva contraseña (mín. 8 caracteres)", KeyboardType.Password, secret = true)
                        PrimaryButton("Cambiar contraseña", enabled = code.length >= 6 && password.length >= 8, loading = busy) {
                            run {
                                auth.verify(mail, code, SupabaseAuth.OtpType.RECOVERY)
                                auth.updatePassword(password)
                                model.didSignIn()
                            }
                        }
                    }
                    AuthStep.INTRO -> {}
                }
                info?.let { Text(it, style = ts(14, color = R.softInk)) }
                AuthLink("Volver") { go(AuthStep.INTRO) }
            }
        }
    }
}

@Composable
private fun AuthField(value: String, onChange: (String) -> Unit, label: String, type: KeyboardType, secret: Boolean = false, words: Boolean = false) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = type, autoCorrectEnabled = false,
            capitalization = if (words) androidx.compose.ui.text.input.KeyboardCapitalization.Words else androidx.compose.ui.text.input.KeyboardCapitalization.None,
        ),
    )
}

@Composable
private fun AuthLink(text: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, style = ts(15, FontWeight.SemiBold, R.primary))
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(R.soft), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = R.softInk, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.size(14.dp))
        Column {
            Text(title, style = ts(16, FontWeight.Bold, R.ink))
            Text(text, style = ts(14, color = R.muted))
        }
    }
}
