package top.yexkr.noticeguard.ui.design

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
data class Screen(val tab: Int, val page: String, val step: Int) {
    val root get() = step < 0 && page.isEmpty()
    val key get() = when {
        step >= 0 -> "guide:$step"
        page.isNotEmpty() -> "page:$page"
        else -> "tab:$tab"
    }
}

@Composable
fun NgScreens(screen: Screen, content: @Composable (Screen) -> Unit) {
    val saved = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = screen,
        modifier = Modifier.background(MiuixTheme.colorScheme.surface).clipToBounds(),
        contentKey = { it.key },
        label = "页面切换",
        transitionSpec = {
            val enter = fadeIn(folmeSpring(damping = 1f, response = 0.24f))
            val exit = fadeOut(folmeSpring(damping = 1f, response = 0.17f))
            // Keep the bottom navigation aligned when switching between peers.
            if (targetState.root && initialState.page.isEmpty()) enter togetherWith exit
            else {
                val back = targetState.root || targetState.step < initialState.step
                val direction = if (back) -1 else 1
                val incoming = slideInHorizontally(folmeSpring(1f, 0.26f)) { direction * it / 5 }
                val outgoing = slideOutHorizontally(folmeSpring(1f, 0.22f)) { -direction * it / 9 }
                (enter + incoming) togetherWith (exit + outgoing)
            }
        },
    ) { shown ->
        // Render the outgoing screen from its own snapshot until its transition completes.
        if (shown.root) saved.SaveableStateProvider(shown.key) { content(shown) }
        else content(shown)
    }
}

@Composable
fun NgExpand(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(folmeSpring(1f, 0.25f), expandFrom = Alignment.Top) + fadeIn(folmeSpring(1f, 0.24f)),
        exit = shrinkVertically(folmeSpring(1f, 0.22f), shrinkTowards = Alignment.Top) + fadeOut(folmeSpring(1f, 0.15f)),
        label = "展开详情",
    ) { Column { content() } }
}

fun Modifier.ngResize() = animateContentSize(folmeSpring(1f, 0.26f))
