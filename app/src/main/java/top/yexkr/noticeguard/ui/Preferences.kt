package top.yexkr.noticeguard.ui

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yexkr.noticeguard.BuildConfig
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.*
import top.yexkr.noticeguard.ui.design.*
import java.text.DateFormat
import java.util.Date

private fun <T> Guard.set(key: Preferences.Key<T>, value: T) = submit {
    settings.put(key, value)
    settings.step(5, Step.DONE)
    reconcile()
}
private fun deliveryText(d: Delivery?) = when (d) {
    Delivery.NEW -> "每次发送新通知"
    Delivery.UPDATE -> "更新已有通知"
    Delivery.SUMMARY -> "仅更新常驻通知"
    null -> "跟随全局"
}

private fun modeText(m: Mode?) = when (m) {
    Mode.SOUND -> "声音和振动"
    Mode.SOUND_ONLY -> "仅声音"
    Mode.VIBRATE -> "仅振动"
    Mode.SILENT -> "静默"
    null -> "跟随全局"
}

private fun policyText(p: Policy?) = when (p) {
    Policy.TITLE -> "A · 用标题或群名，不匹配联系人"
    Policy.MERGE -> "B · 每个应用合并为一条未知发送人"
    Policy.ARCHIVE -> "C · 仅存档，不提醒"
    Policy.DROP -> "D · 不存档"
    null -> "跟随全局"
}

@Composable fun GlobalSettings(g: Guard, p: Preferences) {
    val o = Settings.options(p)
    val context = LocalContext.current
    fun pick(value: Int, key: Preferences.Key<Int>) {
        TimePickerDialog(context, { _, hour, minute -> g.set(key, hour * 60 + minute) }, value / 60, value % 60, true).show()
    }
    fun time(value: Int) = "%02d:%02d".format(value / 60, value % 60)
    NgHeading("提醒偏好")
    NgCard {
        NgChoice("提醒间隔", o.minutes, intervals, { "$it 分钟" }) { g.set(Settings.interval, it) }
        NgChoice("提醒行为", o.delivery, Delivery.entries, ::deliveryText) { g.set(Settings.delivery, it.name) }
        NgExpand(o.delivery != Delivery.SUMMARY) {
            NgChoice("提醒效果", o.mode, Mode.entries, ::modeText) { g.set(Settings.mode, it.name) }
        }
        NgSwitch("逐次延长间隔", o.backoff, "每次翻倍，最长 30 分钟") { g.set(Settings.backoff, it) }
        NgSwitch("免打扰时段", o.quiet, "只更新常驻通知，起止相同则不静音") { g.set(Settings.quiet, it) }
        NgExpand(o.quiet) {
            NgRow("从 ${time(o.start)} 开始") { pick(o.start, Settings.start) }
            NgRow("到 ${time(o.end)} 结束") { pick(o.end, Settings.end) }
            NgSwitch("允许关键联系人穿透", o.passImportant, "免打扰时段内仍按原间隔提醒，不影响系统勿扰") { g.set(Settings.pass, it) }
        }
        NgChoice("识别不到发送人时", o.policy, Policy.entries, ::policyText) { g.set(Settings.policy, it.name) }
        if (p[Settings.policy] == null) NgSwitch("首次识别失败时提示", p[Settings.hint] != false) { g.set(Settings.hint, it) }
        NgSwitch("划掉原通知后继续提醒", o.swipe) { g.set(Settings.swipe, it) }
        NgChoice("单条最多提醒", o.maximum, listOf(0) + (3..50), { if (it == 0) "不限" else "$it 次" }) { g.set(Settings.maximum, it) }
        NgSwitch("24 小时未确认后归档", o.timeout) { g.set(Settings.timeout, it) }
        NgChoice("保留记录", o.retention, listOf(7, 30, 90, 0), { if (it == 0) "永久" else "$it 天" }) { g.set(Settings.retention, it) }
    }
}

@Composable fun PreferencesPage(g: Guard, access: Access,
                                open: (String) -> Unit, guide: () -> Unit) {
    NgPage("设置") {
        if (!access.listener || !access.post || !access.exact || access.weak.isNotEmpty()) item {
            NgCard {
                if (!access.listener) Warning("通知使用权已关闭，无法存档") { access.open(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                if (!access.post) Warning("通知已禁用，无法提醒", access::notificationSettings)
                if (!access.exact) Warning("提醒可能漂移几分钟") { access.open(Intent(SystemSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, access.uri)) }
                access.weak.forEach { c ->
                    Warning("${c.name}：渠道重要性过低") {
                        access.open(Intent(SystemSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(SystemSettings.EXTRA_APP_PACKAGE, access.pkg).putExtra(SystemSettings.EXTRA_CHANNEL_ID, c.id))
                    }
                }
            }
        }
        item { NgCard {
            NgRow("应用白名单", "用开关启用守护，点按应用设置提醒") { open("apps") }
            NgRow("联系人与规则", "联系人黑白名单、别名、关键词与忽略列表") { open("rules") }
        } }
        item { GlobalSettings(g, access.prefs) }
        item {
            NgHeading("权限体检")
            NgCard {
                (1..4).forEach { PermissionRows(g, access, it) }
            }
            if (access.vendor) NgText("自启动、省电策略和最近任务上锁在打开设置页后自动打勾，点按可重新设置。",
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp), muted = true)
        }
        item {
            NgCard {
                NgRow("通知渠道", if (access.weak.isEmpty()) "渠道重要性正常" else "请检查提醒渠道", access::notificationSettings)
                NgRow("最近监听事件") { open("events") }
                NgRow("重新运行引导", click = guide)
            }
        }
        item {
            NgHeading("关于")
            NgCard {
                NgRow("未读守卫 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", "Apache-2.0 · 无联网权限 · 数据仅保存在本机")
                NgRow("在浏览器打开 GitHub Releases") { access.open(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.RELEASES))) }
            }
        }
    }
}

@Composable fun Warning(text: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        NgText(text, Modifier.weight(1f).padding(16.dp), warning = true)
        NgLink("去设置", click)
    }
}

@Composable internal fun AppOverrides(g: Guard, app: MonitoredApp) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.let { IntentCompat.getParcelableExtra(it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java) }
            g.updateApp(app) { copy(sound = uri?.toString()) }
        }
    }
    NgChoice("提醒间隔", app.minutes, listOf(null) + intervals, { if (it == null) "跟随全局" else "$it 分钟" }) { g.updateApp(app) { copy(minutes = it) } }
    NgChoice("提醒行为", app.delivery, listOf(null) + Delivery.entries, ::deliveryText) { g.updateApp(app) { copy(delivery = it) } }
    NgExpand(app.delivery != Delivery.SUMMARY) {
        NgChoice("提醒效果", app.mode, listOf(null) + Mode.entries, ::modeText) { g.updateApp(app) { copy(mode = it) } }
    }
    NgSwitch("穿透免打扰", app.bypass) { g.updateApp(app) { copy(bypass = it) } }
    NgChoice("识别不到发送人时", app.policy, listOf(null) + Policy.entries, ::policyText) { g.updateApp(app) { copy(policy = it) } }
    NgChoice("振动模式", app.vibration, listOf(0, 1, 2), { listOf("默认", "短振两次", "长振")[it] }) { g.updateApp(app) { copy(vibration = it) } }
    NgRow("通知铃声", if (app.sound == null) "系统默认" else "自定义") {
        runCatching {
            picker.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, app.sound?.let(Uri::parse)))
        }.onFailure { Toast.makeText(g, "系统未提供铃声选择器", Toast.LENGTH_SHORT).show() }
    }
    if (app.sound != null) NgLink("恢复默认铃声") { g.updateApp(app) { copy(sound = null) } }
}

@Composable private fun ContactFilter(mode: ContactMode, hasContacts: Boolean, change: (ContactMode) -> Unit) {
    val emptyAllow = mode == ContactMode.ALLOW && !hasContacts
    val hint = when (mode) {
        ContactMode.OFF -> "联系人规则只设置别名和关键联系人，不限制谁能提醒。"
        ContactMode.ALLOW -> if (emptyAllow) "白名单为空，所有应用的新消息都不会提醒。请添加有效的联系人规则。"
            else "所有已启用的应用都只提醒名单内的联系人。无法识别发送人时不提醒。"
        ContactMode.BLOCK -> "匹配联系人规则的新消息只存档，不提醒。其他消息按原规则处理。"
    }
    NgCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NgText("联系人过滤", strong = true)
            NgTabs(listOf("不过滤", "白名单", "黑名单"), mode.ordinal) { change(ContactMode.entries[it]) }
            NgText(hint, muted = !emptyAllow, warning = emptyAllow)
            if (mode != ContactMode.OFF) NgText("同一应用内，同一联系人的未读消息合并为一条提醒。", muted = true)
        }
    }
}

@Composable fun Rules(g: Guard, apps: List<MonitoredApp>, prefs: Preferences, back: () -> Unit) {
    val rules by remember { g.dao.rules() }.collectAsStateWithLifecycle(emptyList())
    val mode = Settings.contactMode(prefs)
    val labels = listOf("联系人", "包含关键词", "排除关键词", "忽略应用", "忽略会话")
    var kind by rememberSaveable { mutableStateOf(Kind.CONTACT) }
    var pattern by rememberSaveable { mutableStateOf("") }
    var extra by rememberSaveable { mutableStateOf("") }
    var pkg by rememberSaveable { mutableStateOf<String?>(null) }
    var important by rememberSaveable { mutableStateOf(false) }
    val enabled = remember(apps) { apps.filter { it.enabled }.map { it.pkg }.toSet() }
    val hasContacts = rules.any { it.kind == Kind.CONTACT && (it.pkg == null || it.pkg in enabled) }
    val names = remember(apps) {
        val counts = apps.groupingBy { it.label }.eachCount()
        apps.associate { it.pkg to if (counts[it.label] == 1) it.label else "${it.label}（${it.pkg}）" }
    }
    fun scopeLabel(key: String?) = if (key == null) "所有已启用应用" else names[key] ?: key
    val available = pkg == null || pkg in enabled
    NgPage("联系人与规则", back) {
        item { ContactFilter(mode, hasContacts) { next ->
            g.submit { settings.put(Settings.contactMode, next.name) }
        } }
        item { NgCard {
            NgChoice("新增规则", kind, Kind.entries.take(3), { labels[it.ordinal] }) { kind = it; extra = "" }
            NgChoice("适用范围", pkg, listOf(null) + enabled, ::scopeLabel) { pkg = it }
            if (!available) NgRow("该应用未启用，请重新选择适用范围")
            else if (enabled.isEmpty()) NgRow("在「应用白名单」启用应用后，可为单个应用添加规则")
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NgField(if (kind == Kind.CONTACT) "发送人原名" else "关键词（普通文本）", pattern) { pattern = it }
                NgField(if (kind == Kind.CONTACT) "显示别名（可选）" else "限发送人原名（可选）", extra) { extra = it }
            }
            if (kind != Kind.CONTACT) NgRow("排除优先，仅影响新通知", "有包含规则时，范围内至少命中一个包含词才会提醒。其余只存档。")
            else if (mode != ContactMode.BLOCK) NgSwitch("关键联系人", important,
                "在「提醒偏好」开启「允许关键联系人穿透」后，此人的消息在免打扰时段也会提醒。") { important = it }
            NgButton("添加规则", Modifier.fillMaxWidth().padding(16.dp), pattern.isNotBlank() && available) {
                val contact = kind == Kind.CONTACT
                val value = extra.trim().ifEmpty { null }
                val rule = Rule(kind = kind, pattern = pattern.trim(), pkg = pkg,
                    contact = if (contact) null else value, display = if (contact) value else null,
                    important = contact && mode != ContactMode.BLOCK && important)
                g.submit { dao.add(rule) }
                pattern = ""; extra = ""; important = false
            }
        } }
        items(rules, key = { it.id }) { rule -> NgCard {
            NgRow("${labels[rule.kind.ordinal]} · ${rule.pattern}", listOfNotNull(scopeLabel(rule.pkg), rule.display,
                rule.contact, if (rule.important) "关键联系人" else null).joinToString(" · "))
            NgLink("删除规则") { g.submit { dao.delete(rule) } }
        } }
    }
}

@Composable fun Events(g: Guard, back: () -> Unit) {
    val events by remember { g.dao.events() }.collectAsStateWithLifecycle(emptyList())
    NgPage("最近监听事件", back) {
        item { NgHeading("最近 50 条 · 不含通知正文") }
        items(events) { e -> NgCard { NgRow(e.pkg, "${DateFormat.getDateTimeInstance().format(Date(e.time))} · ${e.reason?.let { "移除 $it" } ?: "发布"} → ${e.decision}") } }
    }
}
