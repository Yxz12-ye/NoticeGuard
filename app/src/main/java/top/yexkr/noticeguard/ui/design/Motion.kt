package top.yexkr.noticeguard.ui.design

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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

    fun forwardTo(next: Screen): Boolean = when {
        page != next.page -> next.page.isNotEmpty()
        root && next.root -> next.tab > tab
        next.root -> step > 0 // Completing setup advances; backing out of the welcome page pops.
        else -> next.step > step
    }
}

@Composable
internal fun <T> NgSlide(target: T, forward: (T, T) -> Boolean, modifier: Modifier = Modifier,
                         content: @Composable (T) -> Unit) {
    AnimatedContent(
        targetState = target,
        modifier = modifier.background(MiuixTheme.colorScheme.surface).clipToBounds(),
        label = "页面滑动",
        transitionSpec = {
            val sign = if (forward(initialState, targetState)) 1 else -1
            // Equal travel and timing keep adjacent surfaces touching throughout the slide.
            slideInHorizontally(folmeSpring(1f, 0.34f)) { sign * it } togetherWith
                slideOutHorizontally(folmeSpring(1f, 0.34f)) { -sign * it }
        },
    ) { content(it) }
}

@Composable
fun NgScreens(screen: Screen, selecting: Boolean, selectTab: (Int) -> Unit, content: @Composable (Screen) -> Unit) {
    val saved = rememberSaveableStateHolder()
    // A tab change only moves the viewport. Entering a detail page moves the whole shell.
    NgSlide(if (screen.root) screen.copy(tab = 0) else screen, Screen::forwardTo) { level ->
        when {
            level.root -> Column {
                val nav = screen.tab != 0 || !selecting
                val viewport = Modifier.weight(1f).fillMaxWidth()
                NgSlide(level.copy(tab = screen.tab), Screen::forwardTo,
                    if (nav) viewport.consumeWindowInsets(WindowInsets.navigationBars) else viewport) { tab ->
                    saved.SaveableStateProvider("tab:${tab.tab}") { content(tab) }
                }
                if (nav) NgNav(screen.tab, selectTab)
            }
            level.page.isEmpty() -> saved.SaveableStateProvider("guide:${level.step}") { content(level) }
            else -> content(level)
        }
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
