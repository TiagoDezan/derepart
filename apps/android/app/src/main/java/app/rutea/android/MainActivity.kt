package app.rutea.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import app.rutea.android.core.AppModel
import app.rutea.android.ui.RootScreen
import app.rutea.android.ui.RuteaTheme
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        // QA: adb shell am start -n app.rutea.android/.MainActivity --ez demo true --ez forcePro true --ez noSplash true
        val debug = BuildConfig.DEBUG
        model.start(
            demoFlag = debug && intent.getBooleanExtra("demo", false),
            forcePro = debug && intent.getBooleanExtra("forcePro", false),
        )
        if (debug) intent.getStringExtra("apiBaseURL")?.let { model.api.baseUrl = it }
        val skipSplash = savedInstanceState != null || (debug && intent.getBooleanExtra("noSplash", false))
        setContent {
            val dark = when (model.appearance) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            RuteaTheme(dark) { RootScreen(model, showSplash = !skipSplash) }
        }
    }
}
