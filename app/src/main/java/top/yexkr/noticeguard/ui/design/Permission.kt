package top.yexkr.noticeguard.ui.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun NgPermissionIntro(@DrawableRes icon: Int, title: String, description: String) {
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp).background(colors.primary.copy(alpha = 0.10f), CircleShape),
            contentAlignment = Alignment.Center) {
            Image(painterResource(icon), null, Modifier.size(38.dp), colorFilter = ColorFilter.tint(colors.primary))
        }
        Text(title, Modifier.padding(top = 16.dp), color = colors.onSurface,
            style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
        Text(description, Modifier.padding(top = 6.dp), color = colors.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center)
    }
}

@Composable
fun NgPermission(@DrawableRes icon: Int, title: String, description: String, done: Boolean,
                 manual: Boolean = false, open: (() -> Unit)? = null) {
    val colors = MiuixTheme.colorScheme
    val state = when {
        !done -> "待设置"
        manual -> "已处理"
        else -> "已授权"
    }
    val action = if (manual) "去设置" else "去开启"
    BasicComponent(
        modifier = Modifier.semantics { stateDescription = state },
        title = title, summary = description,
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
        startAction = {
            Crossfade(done, animationSpec = folmeSpring(1f, 0.2f), label = "权限状态") { complete ->
                Box(Modifier.size(36.dp).background(
                    if (complete) colors.primary.copy(alpha = 0.12f) else colors.secondaryVariant, CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (complete) Icon(MiuixIcons.Basic.Check, null, Modifier.size(23.dp), colors.primary)
                    else Image(painterResource(icon), null, Modifier.size(20.dp),
                        colorFilter = ColorFilter.tint(colors.onSecondaryVariant))
                }
            }
        },
        endActions = {
            if (!done) Text(action, Modifier.background(colors.primary, CircleShape)
                .padding(horizontal = 13.dp, vertical = 7.dp), color = colors.onPrimary,
                style = MiuixTheme.textStyles.body2)
            else if (open != null) Icon(MiuixIcons.Basic.ArrowRight, null, tint = colors.onSurfaceVariantSummary)
        },
        onClick = open,
        onClickLabel = if (done) "查看系统设置" else action,
        role = if (open != null) Role.Button else null,
    )
}
