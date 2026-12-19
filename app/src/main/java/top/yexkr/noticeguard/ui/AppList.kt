package top.yexkr.noticeguard.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Switch
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.Guard
import top.yexkr.noticeguard.ui.design.*

@Composable
fun AppList(g: Guard, saved: List<MonitoredApp>, access: Access, revision: Int, back: () -> Unit) {
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    val catalog by produceState<AppCatalog?>(null, revision) {
        value = withContext(Dispatchers.IO) { g.readAppCatalog() }
    }
    val picker = rememberSaveableStateHolder()
    BackHandler(detail != null) { detail = null }
    NgSlide(detail, { _, next -> next != null }) { pkg ->
        if (pkg == null) picker.SaveableStateProvider("picker") {
            AppPicker(g, saved, catalog, access, back) { detail = it }
        } else {
            val current = saved.find { it.pkg == pkg }
            val label = catalog?.byPackage?.get(pkg)?.label ?: current?.label ?: pkg
            val app = current?.copy(label = label) ?: MonitoredApp(pkg, label)
            NgPage("独立设置", { detail = null }) {
                item { NgCard {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppIcon(g, pkg, label)
                        Column(Modifier.weight(1f)) {
                            NgText(label, strong = true)
                            NgText(if (app.enabled) "已启用" else "未启用，设置将在启用后生效", muted = true)
                        }
                    }
                } }
                item { NgCard { AppOverrides(g, app) } }
            }
        }
    }
}

@Composable
private fun AppPicker(g: Guard, saved: List<MonitoredApp>, catalog: AppCatalog?, access: Access,
                      back: () -> Unit, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedOnly by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        access.refresh()
    }
    val installedList = rememberLazyListState()
    val selectedList = rememberLazyListState()
    val count = saved.count { it.enabled }
    NgPageLayout("应用白名单", back, action = { NgLink("完成", back) }, header = {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NgSearch("搜索应用名称或包名", query) {
                query = it.take(128)
                installedList.requestScrollToItem(0)
                selectedList.requestScrollToItem(0)
            }
            NgTabs(listOf("已安装", "已启用 $count"), if (selectedOnly) 1 else 0) { selectedOnly = it == 1 }
        }
    }) { modifier ->
        NgSlide(selectedOnly, { _, next -> next }, modifier) { selected ->
            val data = catalog
            val choices = remember(data, saved, selected, query) { data?.choices(saved, selected, query).orEmpty() }
            NgList(Modifier.fillMaxSize(), if (selected) selectedList else installedList) {
                if (data == null) {
                    item { NgHeading("正在读取已安装应用…") }
                    return@NgList
                }
                if (!selected && data.noUserApps) item {
                    ListPermission(data, denied, access) { request.launch(APP_LIST_PERMISSION) }
                }
                if (choices.isEmpty() && (selected || data.apps.isNotEmpty())) item {
                    NgCard {
                        when {
                            selected && count == 0 -> NgRow("还没有启用应用", "前往「已安装」打开应用右侧的开关") { selectedOnly = false }
                            selected -> NgRow("已启用的应用中没有匹配项", "在已安装应用中搜索") { selectedOnly = false }
                            else -> NgRow("没有匹配的应用", "换个名称或包名试试")
                        }
                    }
                }
                items(choices, key = { it.pkg }) { app -> AppChoice(g, app, app.pkg in data.byPackage) { open(app.pkg) } }
            }
        }
    }
}

@Composable
private fun ListPermission(data: AppCatalog, denied: Boolean, access: Access, request: () -> Unit) {
    val ask = data.needsPermission && !denied
    NgCard {
        NgRow(if (ask) "允许读取应用列表" else if (data.apps.isEmpty()) "未读取到应用列表" else "只读取到系统应用",
            if (ask) "用于在本机搜索和选择要守护的应用，不会上传应用列表。"
            else "请在应用详情的权限管理中允许「获取应用列表」。如果系统没有此选项，请尝试重新读取。")
        Row(Modifier.padding(start = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            NgButton(if (ask) "申请权限" else "去设置") {
                if (ask) request() else access.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, access.uri))
            }
            NgLink("重新读取", access.refresh)
        }
    }
}

@Composable
private fun AppChoice(g: Guard, app: MonitoredApp, visible: Boolean, open: () -> Unit) {
    NgCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "打开独立设置", onClick = open)
                .padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(g, app.pkg, app.label)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    NgText(app.label, lines = 1)
                    NgText(app.pkg, muted = true, lines = 1)
                    if (!visible) NgText("未安装或系统不可见", muted = true)
                }
            }
            Switch(app.enabled, { g.setAppEnabled(app, it) },
                Modifier.padding(end = 16.dp).semantics { contentDescription = "启用${app.label}守护" })
        }
    }
}
