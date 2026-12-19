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
        val access = remember(revision, p, apps) { Access(this, p, apps) { revision++ } }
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
                page.isNotEmpty() -> page = ""
                step > 0 -> step--
                step == 0 -> leave()
                else -> tab = 0
            }
        }
        val target = Screen(tab, page, step)
        val selection = remember(target) { mutableStateOf(setOf<Long>()) }
        NgScreens(target, selection.value.isNotEmpty(), { tab = it }) { shown ->
            when {
                shown.page == "apps" -> AppList(g, apps, access, revision) { page = "" }
                shown.step >= 0 -> Guide(g, access, apps, shown.step, steps, { if (step == shown.step) step-- }, { skip ->
                    val current = shown.step
                    if (step == current) {
                        val verified = access.ready(current) && (current != 6 || steps[6] == Step.DONE)
                        val newState = transition(steps[current], skip, verified)
                        g.submit { settings.step(current, newState) }
                        if (current == 6) leave() else step = current + 1
                    }
                }, { step = 1 }, { page = "apps" })
                shown.page == "rules" -> Rules(g, apps, p) { page = "" }
                shown.page == "events" -> Events(g) { page = "" }
                shown.tab == 0 -> Inbox(g, pending, apps, missing, selection,
                    { missing.firstOrNull()?.let { step = it } }, { page = "apps" })
                shown.tab == 1 -> History(g, apps, active = shown == target)
                else -> PreferencesPage(g, access, { page = it }, { step = 0 })
            }
        }
    }
}
