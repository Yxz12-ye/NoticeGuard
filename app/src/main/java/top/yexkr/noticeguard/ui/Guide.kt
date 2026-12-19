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
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.*
import top.yexkr.noticeguard.ui.design.*

val titles = listOf("未读守卫", "通知使用权", "发送通知", "后台运行", "准时提醒", "选择与偏好", "测试提醒")

class Access(val context: Context, val prefs: Preferences, apps: List<MonitoredApp>) {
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
    fun open(intent: Intent) {
        if (runCatching { context.startActivity(intent) }.isFailure) {
            Toast.makeText(context, "当前系统不支持直达，请在应用详情中手动设置。", Toast.LENGTH_LONG).show()
            runCatching { context.startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) }
        }
    }
    fun notificationSettings() = open(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(SystemSettings.EXTRA_APP_PACKAGE, pkg))
}

@Composable fun PermissionRows(g: Guard, a: Access, i: Int) {
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { g.submit() }
    val status = if (a.ready(i)) "✓ 已开启" else "去开启"
    when (i) {
        1 -> NgRow("通知使用权 · $status", if (a.listener) "仅存档白名单内的应用" else
            "允许读取通知副本。HyperOS：设置 → 隐私保护 → 特殊权限设置 → 通知使用权 → 未读守卫。若受限，在应用详情右上角允许受限设置。") {
            a.open(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        2 -> {
            NgRow("发送通知 · $status", "关闭后无法显示提醒或常驻计数。") {
                if (!a.post && Build.VERSION.SDK_INT >= 33) request.launch(Manifest.permission.POST_NOTIFICATIONS)
                else a.notificationSettings()
            }
            if (!a.post) NgLink("已拒绝？打开系统通知设置") { a.notificationSettings() }
        }
        3 -> {
            if (a.vendor) {
                val paths = listOf("自启动" to "应用设置 → 权限管理 → 后台自启动",
                    "省电策略" to "应用详情 → 省电策略 → 无限制", "最近任务上锁" to "打开最近任务，长按未读守卫卡片，点锁形图标")
                paths.forEachIndexed { index, (label, detail) ->
                    val key = Settings.background(index)
                    val done = a.prefs[key] == true
                    NgRow("$label · ${if (done) "✓ 已开启" else "去开启"}", detail) {
                        a.open(when (index) {
                            0 -> Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                            1 -> Intent("miui.intent.action.HIDDEN_APPS_CONFIG_ACTIVITY").setPackage("com.miui.powerkeeper")
                                .putExtra("package_name", a.pkg).putExtra("package_label", "未读守卫")
                            else -> Intent().setClassName("com.miui.home", "com.miui.home.recents.RecentsActivity")
                        })
                    }
                    NgSwitch("我已完成：$label", done) { g.submit { settings.put(key, it) } }
                }
            }
            NgRow("忽略电池优化 · ${if (a.battery) "✓ 已开启" else "去开启"}", "减少锁屏后提醒延迟。") {
                a.open(if (a.battery) Intent(SystemSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    else Intent(SystemSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, a.uri))
            }
        }
        4 -> NgRow("闹钟与提醒 · $status", if (!a.exact) "提醒可能漂移几分钟。不开启也可使用。" else "允许更准时地提醒你。",
            if (Build.VERSION.SDK_INT >= 31) ({ a.open(Intent(SystemSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, a.uri)) }) else null)
    }
}

@Composable fun Guide(g: Guard, access: Access, apps: List<MonitoredApp>, index: Int, steps: List<Step>,
                      back: () -> Unit, advance: (Boolean) -> Unit, diagnose: () -> Unit) {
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
                    NgRow("后台运行与开机恢复", "前台服务、电池优化例外、自启动和唤醒锁")
                    NgRow("闹钟与振动", "按间隔触发提醒，可选择静默")
                }
            }
            in 1..4 -> item { NgCard { PermissionRows(g, access, index) } }
            5 -> {
                item { GlobalSettings(g, access.prefs) }
                whitelist(g, apps, false)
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
