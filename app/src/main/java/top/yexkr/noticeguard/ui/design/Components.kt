package top.yexkr.noticeguard.ui.design

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable fun NgTheme(content: @Composable () -> Unit) = MiuixTheme(remember { ThemeController() }, content = content)

@Composable
fun NgPage(title: String, back: (() -> Unit)? = null, action: @Composable () -> Unit = {},
           bottom: @Composable () -> Unit = {}, listState: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    NgPageLayout(title, back, action, bottom) { modifier -> NgList(modifier, listState, content) }
}

@Composable
fun NgPageLayout(title: String, back: (() -> Unit)?, action: @Composable () -> Unit,
                 bottom: @Composable () -> Unit = {}, header: @Composable () -> Unit = {},
                 content: @Composable (Modifier) -> Unit) {
    val scroll = MiuixScrollBehavior()
    Scaffold(topBar = {
        Column {
            TopAppBar(title, scrollBehavior = scroll, navigationIcon = {
                if (back != null) NgLink("‹ 返回", back)
            }, actions = { action() })
            header()
        }
    }, bottomBar = bottom) { padding ->
        content(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection).padding(padding).imePadding())
    }
}

@Composable
fun NgList(modifier: Modifier, state: LazyListState, content: LazyListScope.() -> Unit) {
    LazyColumn(modifier, state = state, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable fun NgNav(tab: Int, select: (Int) -> Unit) {
    val icons = listOf(Icons.Default.Notifications, Icons.Default.DateRange, Icons.Default.Settings)
    NavigationBar {
        listOf("待确认", "历史", "设置").forEachIndexed { i, label ->
            NavigationBarItem(i == tab, { select(i) }, icons[i], label,
                colors = NavigationBarDefaults.navigationBarItemColors(selectedContentColor = MiuixTheme.colorScheme.primary))
        }
    }
}

@Composable fun NgTabs(labels: List<String>, index: Int, select: (Int) -> Unit) =
    TabRow(labels, index, select, Modifier.fillMaxWidth())

@Composable fun NgCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Card(modifier.fillMaxWidth(), content = content)

@Composable fun NgHeading(title: String) = SmallTitle(title)
@Composable fun NgRow(title: String, summary: String? = null, click: (() -> Unit)? = null) =
    BasicComponent(title = title, summary = summary, onClick = click,
        endActions = { if (click != null) NgText("›", muted = true) })

@Composable fun NgSwitch(title: String, checked: Boolean, summary: String? = null, change: (Boolean) -> Unit) =
    SwitchPreference(checked, change, title, summary = summary)

@Composable fun NgCheck(checked: Boolean, click: (() -> Unit)?) = Checkbox(ToggleableState(checked), click)

@Composable fun NgText(value: String, modifier: Modifier = Modifier, muted: Boolean = false,
                       strong: Boolean = false, warning: Boolean = false, lines: Int = Int.MAX_VALUE) {
    val c = MiuixTheme.colorScheme
    val t = MiuixTheme.textStyles
    Text(value, modifier, color = when { warning -> c.error; muted -> c.onSurfaceVariantSummary; else -> c.onSurface },
        style = when { strong -> t.title4; muted -> t.footnote1; else -> t.main },
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable fun NgLink(text: String, click: () -> Unit) = Text(text,
    Modifier.clickable(onClick = click).padding(horizontal = 14.dp, vertical = 12.dp),
    color = MiuixTheme.colorScheme.primary, style = MiuixTheme.textStyles.body1)

@Composable fun NgButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, click: () -> Unit) =
    TextButton(text, click, modifier, enabled, colors = ButtonDefaults.textButtonColors(
        color = MiuixTheme.colorScheme.primary, textColor = MiuixTheme.colorScheme.onPrimary))

@Composable fun NgSearch(label: String, text: String, change: (String) -> Unit) =
    TextField(text, change, Modifier.fillMaxWidth(), label = label, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.padding(start = 14.dp).size(22.dp), MiuixTheme.colorScheme.onSurfaceVariantSummary) },
        trailingIcon = if (text.isEmpty()) null else ({ NgLink("清空") { change("") } }))

@Composable fun NgField(label: String, text: String, change: (String) -> Unit) =
    TextField(text, change, Modifier.fillMaxWidth(), label = label, singleLine = true)

@Composable fun NgDots(step: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        repeat(7) { i ->
            Spacer(Modifier.size(if (i == step) 22.dp else 7.dp, 7.dp).background(
                if (i <= step) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryVariant, CircleShape))
        }
    }
}

@Composable fun NgConfirm(title: String, dismiss: () -> Unit, confirm: () -> Unit) {
    WindowDialog(show = true, title = title, onDismissRequest = dismiss) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("取消", dismiss, Modifier.weight(1f))
            NgButton("确定", Modifier.weight(1f), click = confirm)
        }
    }
}

@Composable fun <T> NgChoice(title: String, value: T, choices: List<T>,
                             label: (T) -> String, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    NgRow(title, label(value)) { open = true }
    if (open) WindowDialog(show = true, title = title, onDismissRequest = { open = false }) {
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(choices) { option ->
                BasicComponent(title = label(option), endActions = { RadioButton(value == option, null) },
                    onClick = { open = false; change(option) })
            }
        }
    }
}
@Composable fun NgLogo() {
    Image(androidx.compose.ui.res.painterResource(top.yexkr.noticeguard.R.drawable.ic_guard), null,
        Modifier.padding(20.dp).size(64.dp).background(MiuixTheme.colorScheme.primary, CircleShape).padding(13.dp))
}
@Composable fun NgMonogram(label: String) {
    Box(Modifier.size(34.dp).background(MiuixTheme.colorScheme.secondaryVariant, CircleShape),
        contentAlignment = Alignment.Center) {
        Text(label.take(1), color = MiuixTheme.colorScheme.primary, style = MiuixTheme.textStyles.main)
    }
}
