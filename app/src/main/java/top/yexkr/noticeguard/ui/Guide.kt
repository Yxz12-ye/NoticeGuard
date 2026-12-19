package top.yexkr.noticeguard.ui

import android.Manifest
import android.app.NotificationManager
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import top.yexkr.noticeguard.R
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.*
import top.yexkr.noticeguard.ui.design.*

val titles = listOf("未读守卫", "通知使用权", "发送通知", "后台运行", "准时提醒", "选择与偏好", "测试提醒")

class Access(val context: Context, val prefs: Preferences, apps: List<MonitoredApp>, val refresh: () -> Unit) {
    private val alerts = context.guard.alerts
    private val manager = alerts.manager
    val pkg = context.packageName
    val uri: Uri = Uri.parse("package:$pkg")
    val listener = manager.isNotificationListenerAccessGranted(ComponentName(context, Listener::class.java))
    val post = alerts.allowed()
    val vendor = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.lowercase() in setOf("redmi", "poco")
    val battery = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pkg)
    val exact = alerts.exact()
    val weak = buildList {
        val o = Settings.options(prefs)
        add(STATUS)
        if (o.delivery != Delivery.SUMMARY) add(alerts.channel(null, o.mode))
        apps.filter { it.enabled && (it.delivery ?: o.delivery) != Delivery.SUMMARY }
            .forEach { add(alerts.channel(it, it.mode ?: o.mode)) }
    }.distinct().mapNotNull(manager::getNotificationChannel).filter {
        val silent = it.id == STATUS || it.id == Mode.SILENT.name
        it.importance < if (silent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT
    }
    fun ready(i: Int) = when (i) {
        1 -> listener
        2 -> post
        3 -> battery && (!vendor || (0..2).all { prefs[Settings.background(it)] == true })
        4 -> exact
        else -> true
    }
    fun open(intent: Intent): Boolean {
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
        val fallback = Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        val opened = runCatching { context.startActivity(fallback) }.isSuccess
        Toast.makeText(context, if (opened) "无法直接打开，请在应用详情中设置。" else "无法打开设置，请手动前往。",
            Toast.LENGTH_LONG).show()
        return opened
    }

    fun notificationSettings() {
        open(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SystemSettings.EXTRA_APP_PACKAGE, pkg))
    }
}

@Composable private fun BackgroundRows(g: Guard, a: Access) {
    // HyperOS exposes no reliable readback for these three controls. Keep using the old
    // preference keys so an upgrade never asks users to complete them a second time.
    if (a.vendor) {
        @Composable fun vendorRow(index: Int, icon: Int, title: String, detail: String, intent: Intent) {
            val key = Settings.background(index)
            val done = a.prefs[key] == true
            NgPermission(icon, title, detail, done, manual = true) {
                if (a.open(intent) && !done) g.submit { settings.put(key, true) }
            }
        }
        vendorRow(0, R.drawable.ic_perm_boot, "后台自启动", "在权限管理中允许未读守卫自启动",
            Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        vendorRow(1, R.drawable.ic_perm_battery, "省电策略", "将应用省电策略设为「无限制」",
            Intent("miui.intent.action.HIDDEN_APPS_CONFIG_ACTIVITY").setPackage("com.miui.powerkeeper")
                .putExtra("package_name", a.pkg).putExtra("package_label", "未读守卫"))
        vendorRow(2, R.drawable.ic_perm_lock, "最近任务上锁", "在最近任务中长按应用卡片，点锁形图标",
            Intent().setClassName("com.miui.home", "com.miui.home.recents.RecentsActivity"))
    }
    NgPermission(R.drawable.ic_perm_shield, "忽略电池优化", "减少锁屏后的提醒延迟", a.battery) {
        a.open(if (a.battery) Intent(SystemSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, a.uri))
    }
}

@Composable fun PermissionRows(g: Guard, a: Access, i: Int) {
    when (i) {
        1 -> NgPermission(R.drawable.ic_perm_access, "通知使用权", "读取并保存白名单应用的通知", a.listener) {
            a.open(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        2 -> {
            var denied by rememberSaveable { mutableStateOf(false) }
            val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                denied = !granted
                a.refresh()
                g.submit()
            }
            NgPermission(R.drawable.ic_perm_bell, "发送通知", "显示新提醒和待确认条数", a.post) {
                if (!a.post && !denied && Build.VERSION.SDK_INT >= 33) request.launch(Manifest.permission.POST_NOTIFICATIONS)
                else a.notificationSettings()
            }
            NgExpand(denied && !a.post) {
                NgLink("打开系统通知设置") { a.notificationSettings() }
            }
        }
        3 -> BackgroundRows(g, a)
        4 -> NgPermission(R.drawable.ic_perm_alarm, "闹钟与提醒", "按设定的间隔准时提醒", a.exact,
            open = if (Build.VERSION.SDK_INT >= 31) ({ a.open(Intent(SystemSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, a.uri)) }) else null)
    }
}

@Composable private fun PermissionStep(g: Guard, a: Access, index: Int) {
    when (index) {
        1 -> NgPermissionIntro(R.drawable.ic_perm_access, "通知消失，消息仍在",
            "即使原应用撤回了通知，你仍能在待确认列表里找到它。")
        2 -> NgPermissionIntro(R.drawable.ic_perm_bell, "在通知栏直接确认",
            "收到提醒时，点「已读」就能停止这条消息的后续提醒。")
        3 -> NgPermissionIntro(R.drawable.ic_perm_shield, "锁屏后也能收到提醒",
            if (a.vendor) "请在系统中逐项设置。前三项打开后自动打勾，无需回来确认。"
            else "允许未读守卫在后台运行，减少系统省电策略的影响。")
        4 -> NgPermissionIntro(R.drawable.ic_perm_alarm, "让提醒更准时",
            if (a.exact) "系统允许未读守卫使用精确闹钟。" else "这项权限可选。跳过后仍会提醒，但可能延迟几分钟。")
    }
    NgCard { PermissionRows(g, a, index) }
    if (index == 1 && !a.listener) {
        val help = if (a.vendor) "HyperOS：设置 → 隐私保护 → 特殊权限设置 → 通知使用权，选择未读守卫。\n" else ""
        NgText(help + "如果系统提示设置受限，请在应用详情右上角选择「允许受限设置」。",
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp), muted = true)
    }
}

@Composable fun Guide(g: Guard, access: Access, apps: List<MonitoredApp>, index: Int, steps: List<Step>,
                      back: () -> Unit, advance: (Boolean) -> Unit, diagnose: () -> Unit, pickApps: () -> Unit) {
    val passed = steps[6] == Step.DONE

    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    NgPage(titles[index], if (index > 0) back else null, action = { NgLink("跳过") { advance(true) } },
        bottom = {
            NgButton(if (index == 6) "进入待确认" else if (index == 5) "完成设置" else "下一步",
                Modifier.navigationBarsPadding().fillMaxWidth().padding(20.dp), index != 6 || passed) { advance(false) }
        }) {
        item { NgDots(index) }
        when (index) {
            0 -> item {
                NgCard {
                    NgLogo()
                    NgRow("通知撤回，消息还在", "只旁听你选择的应用，留一份通知副本。打开微信不会自动已读，确认前仍会提醒。数据只存在本机，没有联网权限。")
                    NgHeading("权限清单")
                    NgRow("通知使用权与发送通知", "读取消息、显示待确认数量和提醒")
                    NgRow("已安装应用列表", "仅在选择白名单时读取，方便搜索应用")
                    NgRow("后台运行与开机恢复", "前台服务、电池优化例外、自启动和唤醒锁")
                    NgRow("闹钟与振动", "按间隔触发提醒，可选择静默")
                }
            }
            in 1..4 -> item { Column { PermissionStep(g, access, index) } }
            5 -> {
                item {
                    val count = apps.count { it.enabled }
                    NgCard { NgRow("选择要守护的应用", if (count == 0) "打开应用右侧的开关，未启用的应用不会存档" else "已启用 $count 个应用", pickApps) }
                }
                item { GlobalSettings(g, access.prefs) }
            }
            6 -> item {
                NgCard {
                    NgRow(if (passed) "✓ 测试已通过" else "最后，试着确认一条消息",
                        "发送本机测试通知后，下拉通知栏，在未读守卫的提醒上点「已读」。测试会立即振动一次。")
                    NgButton("发送测试提醒", Modifier.fillMaxWidth().padding(16.dp)) {

                        failed = false
                        scope.launch {
                            g.settings.step(6, Step.TODO)
                            failed = !access.listener || !g.alerts.sample()
                        }
                    }
                    if (failed) NgText("测试未能发出，请先开启通知使用权及通知渠道。", Modifier.padding(16.dp), warning = true)
                    if (!passed) NgRow("没收到？检查权限", "检查通知使用权、发送权限和「仅振动」渠道；也可以跳过，稍后重试。", diagnose)
                }
            }
        }
    }
}
