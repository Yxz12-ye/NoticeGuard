package top.yexkr.noticeguard

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yexkr.noticeguard.data.Settings
import top.yexkr.noticeguard.engine.*
import top.yexkr.noticeguard.ui.*
import top.yexkr.noticeguard.ui.design.*

class MainActivity : ComponentActivity() {
    private var revision by mutableIntStateOf(0)
    private var destination by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) destination = intent.action
        setContent { NgTheme { App() } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        destination = intent.action
    }
    override fun onResume() {
        super.onResume()
        revision++
        guard.submit()
    }

    @Composable private fun App() {
        val g = guard
        val prefs by g.settings.data.collectAsStateWithLifecycle(null)
        val p = prefs ?: return
        val apps by remember { g.dao.apps() }.collectAsStateWithLifecycle(emptyList())
        val pending by remember { g.dao.pending() }.collectAsStateWithLifecycle(emptyList())
        val access = remember(revision, p, apps) { Access(this, p, apps) }
        val steps = Settings.steps(p)
        val missing = steps.indices.filter { steps[it] != Step.DONE || !access.ready(it) }
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var page by rememberSaveable { mutableStateOf("") }
        var step by rememberSaveable { mutableIntStateOf(if (p[Settings.entered] == true) -1 else 0) }
        LaunchedEffect(destination) {
            if (destination == "settings") { tab = 2; page = ""; step = -1 }
            destination = null
        }
        LaunchedEffect(access, steps, step) {
            // Permissions granted later in system settings also complete skipped steps.
            for (i in 1..4) {
                if (i != step && access.ready(i) && steps[i] != Step.DONE) g.settings.step(i, Step.DONE)
                if (!access.ready(i) && steps[i] == Step.DONE) g.settings.step(i, Step.TODO)
            }
        }
        fun leave() {
            g.submit { settings.put(Settings.entered, true) }
            step = -1; tab = 0; page = ""
        }
        BackHandler(step >= 0 || page.isNotEmpty() || tab != 0) {
            when {
                step > 0 -> step--
                step == 0 -> leave()
                page.isNotEmpty() -> page = ""
                else -> tab = 0
            }
        }
        val nav: @Composable () -> Unit = { NgNav(tab) { tab = it } }
        key(step, tab, page) {
            when {
                step >= 0 -> Guide(g, access, apps, step, steps, { step-- }, { skip ->
                    val current = step
                    val newState = transition(steps[current], skip, access.ready(current) && (current != 6 || steps[6] == Step.DONE))
                    g.submit { settings.step(current, newState) }
                    if (current == 6) leave() else step++
                }, { step = 1 })
                page == "apps" -> AppList(g, apps) { page = "" }
                page == "rules" -> Rules(g, apps) { page = "" }
                page == "events" -> Events(g) { page = "" }
                tab == 0 -> Inbox(g, pending, apps, missing, nav, { step = missing.first() }, { page = "apps" })
                tab == 1 -> History(g, apps, nav)
                else -> PreferencesPage(g, access, nav, { page = it }, { step = 0 })
            }
        }
    }
}
