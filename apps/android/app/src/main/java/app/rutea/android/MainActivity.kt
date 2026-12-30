package app.rutea.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import app.rutea.android.core.AppLink
import app.rutea.android.core.AppModel
import app.rutea.android.ui.RootScreen
import app.rutea.android.ui.RuteaTheme
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    private val model: AppModel by lazy { AppModel.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        // QA: adb shell am start -n app.rutea.android/.MainActivity --ez demo true --ez forcePro true --ez noSplash true [--ez nudgesDue true] [--ez demoTruck true] [--es demoFleet manager|driver|new [--ez demoNoPlan true]]
        val debug = BuildConfig.DEBUG
        app.rutea.android.core.DemoBackend.withTruck = debug && intent.getBooleanExtra("demoTruck", false)
        app.rutea.android.core.DemoBackend.noPlan = debug && intent.getBooleanExtra("demoNoPlan", false)
        app.rutea.android.core.DemoBackend.fleetRole = if (debug) intent.getStringExtra("demoFleet") else null
        if (debug) intent.getStringExtra("apiBaseURL")?.let { model.api.baseUrl = it }
        if (debug) intent.getStringExtra("apiToken")?.let { model.api.auth.useTestToken(it) }
        model.start(
            demoFlag = debug && intent.getBooleanExtra("demo", false),
            forcePro = debug && intent.getBooleanExtra("forcePro", false),
        )
        if (debug && intent.getBooleanExtra("nudgesDue", false)) model.makeNudgesDue()
        if (savedInstanceState == null) follow(intent)
        val skipSplash = savedInstanceState != null || model.link != null || (debug && intent.getBooleanExtra("noSplash", false))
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** From the widget or a notification. */
    private fun follow(intent: Intent) {
        val link = AppLink.entries.firstOrNull { it.name == intent.getStringExtra("link") } ?: return
        if (link == AppLink.FAILED) model.failingStop = intent.getStringExtra("stop")
        model.link = link
    }

    override fun onStart() { super.onStart(); model.inFront = true; model.sendPending() }
    override fun onStop() { model.inFront = false; super.onStop() }
}
