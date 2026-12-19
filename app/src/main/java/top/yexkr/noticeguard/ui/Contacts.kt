package top.yexkr.noticeguard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.Guard
import top.yexkr.noticeguard.engine.intervals
import top.yexkr.noticeguard.ui.design.*

private enum class DetailPage { APP, CONTACTS, EDIT }

internal fun toggleText(value: Boolean?, inherit: String) = when (value) {
    true -> "开启"
    false -> "关闭"
    null -> inherit
}

private fun handlingText(value: Handling?) = when (value) {
    Handling.REMIND -> "正常提醒"
    Handling.ARCHIVE -> "仅存档"
    Handling.IGNORE -> "完全忽略"
    null -> "跟随应用"
}

@Composable
internal fun AppDetails(g: Guard, app: MonitoredApp, back: () -> Unit) {
    val contacts by remember(app.pkg) { g.dao.contacts(app.pkg) }.collectAsStateWithLifecycle(null)
    var page by rememberSaveable { mutableStateOf(DetailPage.APP) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val saved = rememberSaveableStateHolder()
    fun pop() {
        when (page) {
            DetailPage.EDIT -> page = DetailPage.CONTACTS
            DetailPage.CONTACTS -> page = DetailPage.APP
            DetailPage.APP -> back()
        }
    }
    BackHandler(page != DetailPage.APP) { pop() }
    NgSlide(page, { from, to -> to > from }) { shown ->
        when (shown) {
            DetailPage.APP -> saved.SaveableStateProvider("app") {
                NgPage("独立设置", back) {
                    item { NgCard {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AppIcon(g, app.pkg, app.label)
                            Column(Modifier.weight(1f)) {
                                NgText(app.label, strong = true)
                                NgText(if (app.enabled) "已启用" else "未启用，设置将在启用后生效", muted = true)
                            }
                        }
                    } }
                    item {
                        NgHeading("联系人")
                        NgCard {
                            NgChoice("未匹配联系人", app.unmatched, Handling.entries, ::handlingText) {
                                g.updateApp(app) { copy(unmatched = it) }
                            }
                            NgRow("联系人独立设置", contacts?.let { "${it.size} 人" }) { page = DetailPage.CONTACTS }
                        }
                        val hint = when (app.unmatched) {
                            Handling.REMIND -> "未单独设置的人按本应用的提醒偏好处理。"
                            Handling.ARCHIVE -> "未匹配的新消息只存档，不提醒。"
                            Handling.IGNORE -> "未匹配的新消息不存档，也不提醒。"
                        }
                        NgText(hint, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), muted = true)
                    }
                    item { NgHeading("提醒偏好"); NgCard { AppOverrides(g, app) } }
                }
            }
            DetailPage.CONTACTS -> saved.SaveableStateProvider("contacts") {
                ContactList(app, contacts.orEmpty(), ::pop) { sender ->
                    editing = sender
                    page = DetailPage.EDIT
                }
            }
            DetailPage.EDIT -> contacts?.let { list ->
                val original = list.find { it.sender == editing }
                if (editing == null || original != null) ContactEditor(g, app, list, original, ::pop)
            }
        }
    }
}

@Composable
private fun ContactList(app: MonitoredApp, contacts: List<Contact>, back: () -> Unit, open: (String?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val matches = contacts.filter { it.sender.contains(term, true) || it.display?.contains(term, true) == true }
    NgPage("${app.label} · 联系人", back, action = { NgLink("新增") { open(null) } }) {
        item { NgSearch("搜索联系人或别名", query) { query = it } }
        if (matches.isEmpty()) item { NgCard {
            if (contacts.isEmpty()) NgRow("还没有独立设置", "点右上角「新增」，按通知中的发送人原名添加。")
            else NgRow("没有匹配的联系人")
        } }
        items(matches, key = { it.sender }) { contact ->
            val summary = if ((contact.handling ?: app.unmatched) == Handling.REMIND) {
                listOfNotNull(handlingText(contact.handling), contact.minutes?.let { "每 $it 分钟" },
                    contact.mode?.let(::modeText), if (contact.bypass == true) "穿透免打扰" else null).joinToString(" · ")
            } else handlingText(contact.handling ?: app.unmatched)
            NgCard { NgRow(contact.display?.let { "$it（${contact.sender}）" } ?: contact.sender, summary) { open(contact.sender) } }
        }
    }
}

@Composable
private fun ContactEditor(g: Guard, app: MonitoredApp, contacts: List<Contact>, original: Contact?, back: () -> Unit) {
    var sender by rememberSaveable { mutableStateOf(original?.sender.orEmpty()) }
    var alias by rememberSaveable { mutableStateOf(original?.display.orEmpty()) }
    var handling by rememberSaveable { mutableStateOf(if (original == null) Handling.REMIND else original.handling) }
    var minutes by rememberSaveable { mutableStateOf(original?.minutes) }
    var delivery by rememberSaveable { mutableStateOf(original?.delivery) }
    var mode by rememberSaveable { mutableStateOf(original?.mode) }
    var bypass by rememberSaveable { mutableStateOf(original?.bypass) }
    var backoff by rememberSaveable { mutableStateOf(original?.backoff) }
    var confirm by remember { mutableStateOf(false) }
    val name = sender.trim()
    val duplicate = original == null && contacts.any { it.sender == name }
    if (confirm && original != null) NgConfirm("删除「${original.sender}」的独立设置？", { confirm = false }) {
        g.submit { dao.delete(original); reconcile() }
        confirm = false
        back()
    }
    NgPage(if (original == null) "新增联系人" else "编辑联系人", back) {
        item {
            NgHeading(app.label)
            NgCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (original == null) NgField("发送人原名", sender) { sender = it }
                    else NgText(original.sender, strong = true)
                    if (duplicate) NgText("该联系人已存在，请返回列表编辑。", warning = true)
                    NgField("显示别名（可选）", alias) { alias = it }
                }
                NgChoice("消息处理", handling, listOf(null) + Handling.entries, ::handlingText) { handling = it }
            }
        }
        if ((handling ?: app.unmatched) == Handling.REMIND) item {
            NgHeading("提醒偏好")
            NgCard {
                NgChoice("提醒间隔", minutes, listOf(null) + intervals, { if (it == null) "跟随应用" else "$it 分钟" }) { minutes = it }
                NgChoice("提醒行为", delivery, listOf(null) + Delivery.entries, { it?.let(::deliveryText) ?: "跟随应用" }) { delivery = it }
                NgExpand((delivery ?: app.delivery) != Delivery.SUMMARY) {
                    NgChoice("提醒效果", mode, listOf(null) + Mode.entries, { it?.let(::modeText) ?: "跟随应用" }) { mode = it }
                }
                NgChoice("穿透免打扰", bypass, listOf(null, true, false), { toggleText(it, "跟随应用") }) { bypass = it }
                NgChoice("逐次延长间隔", backoff, listOf(null, true, false), { toggleText(it, "跟随应用") }) { backoff = it }
            }
        }
        item {
            NgButton("保存", Modifier.fillMaxWidth(), name.isNotEmpty() && !duplicate) {
                val contact = Contact(app.pkg, name, alias.trim().ifEmpty { null }, handling, minutes, delivery, mode, bypass, backoff)
                g.submit { dao.save(contact); reconcile() }
                back()
            }
        }
        if (original != null) item { NgLink("删除独立设置") { confirm = true } }
    }
}
