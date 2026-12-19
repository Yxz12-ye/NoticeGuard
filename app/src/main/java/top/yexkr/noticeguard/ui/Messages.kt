package top.yexkr.noticeguard.ui

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.data.Record
import top.yexkr.noticeguard.data.State
import top.yexkr.noticeguard.engine.Guard
import top.yexkr.noticeguard.ui.design.*
import java.time.*
import java.time.format.DateTimeFormatter

@Composable fun Inbox(g: Guard, pending: List<Record>, apps: List<MonitoredApp>, missing: List<Int>,
                      selection: MutableState<Set<Long>>, fix: () -> Unit, whitelist: () -> Unit) {
    var grouped by rememberSaveable { mutableStateOf(false) }
    var selected by selection
    var confirm by remember { mutableStateOf(false) }
    val ids = pending.map { it.id }.toSet()
    LaunchedEffect(ids) { selected = selected.intersect(ids) }
    fun ack(targets: Set<Long>) {
        g.submit { ack(targets, Source.APP_LIST) }
        selected = emptySet()
    }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    if (confirm) NgConfirm("将这 ${ids.size} 条消息全部标为已读？", { confirm = false }) {
        confirm = false; ack(ids)
    }
    NgPage("待确认 ${pending.size}", action = {
        if (selected.isNotEmpty()) NgLink("取消") { selected = emptySet() }
        else if (pending.isNotEmpty()) NgLink("全部已读") { confirm = true }
    }, bottom = {
        if (selected.isNotEmpty()) Row(Modifier.navigationBarsPadding().padding(16.dp)) {
            NgLink("全选") { selected = ids }
            NgButton("已读 (${selected.size})", Modifier.weight(1f)) { ack(selected) }
        }
    }) {
        if (missing.isNotEmpty()) item {
            NgCard { NgRow("还有 ${missing.size} 项设置待完成", missing.joinToString(" · ") { titles[it] }, fix) }
        }
        if (apps.none { it.enabled }) item { NgCard { NgRow("选择要守护的应用", "白名单为空，不会存档任何新通知。", whitelist) } }
        if (pending.isEmpty()) item {
            NgCard { NgLogo(); NgRow("暂无待确认消息", "源应用撤回通知后，副本仍会留在这里。左滑或勾选即可确认，长按可多选。") }
        } else {
            item { NgTabs(listOf("按时间", "按应用"), if (grouped) 1 else 0) { grouped = it == 1 } }
            val groups = if (grouped) pending.groupBy { it.appPkg }.values else listOf(pending)
            groups.forEach { group ->
                if (grouped) item { NgHeading("${group.first().appLabel} · ${group.size}") }
                items(group, key = { it.id }) { r ->
                    val checked = r.id in selected
                    val toggle = { selected = if (checked) selected - r.id else selected + r.id }
                    MessageCard(g, r, checked, toggle, selected.isNotEmpty()) { ack(setOf(r.id)) }
                }
            }
        }
    }
}

@Composable internal fun AppIcon(g: Guard, pkg: String, label: String) {
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { g.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    icon?.let { Image(it, null, Modifier.size(34.dp)) } ?: NgMonogram(label)
}

private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable private fun MessageCard(g: Guard, r: Record, checked: Boolean = false, toggle: () -> Unit = {},
                                    selecting: Boolean = false, read: (() -> Unit)? = null) {
    var expanded by remember { mutableStateOf(false) }
    var ignore by remember { mutableStateOf<Boolean?>(null) }
    ignore?.let { all ->
        NgConfirm(if (all) "永久忽略 ${r.appLabel}？" else "忽略此会话并归档？", { ignore = null }) {
            ignore = null
            g.submit { ignore(r, all) }
        }
    }
    val swipe = if (read == null) Modifier else Modifier.pointerInput(r.id) {
        var moved = 0f
        detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = {
            if (moved < -88.dp.toPx()) read()
        }) { _, dx -> moved += dx }
    }
    NgCard(Modifier.ngResize()) {
        Column(swipe.fillMaxWidth().combinedClickable(onClick = {
            if (selecting) toggle() else expanded = !expanded
        }, onLongClick = if (read != null) toggle else null).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppIcon(g, r.appPkg, r.appLabel)
                Column(Modifier.weight(1f)) {
                    NgText(r.name + if (r.msgCount > 1) " (${r.msgCount})" else "", strong = true, lines = 1)
                    NgText("${r.appLabel} · ${stamp.format(Instant.ofEpochMilli(r.updatedAt).atZone(ZoneId.systemDefault()))}", muted = true, lines = 1)
                }
                if (read != null) NgCheck(checked, if (selecting) toggle else read)
            }
            if (r.body.isNotBlank()) NgText(if (expanded) r.body else r.body.takeLast(300), lines = if (expanded) Int.MAX_VALUE else 2)
            if (read != null) {
                val next = r.nextRemindAt
                val now by produceState(System.currentTimeMillis(), next) {
                    while (next != null && value < next) { delay(1000); value = System.currentTimeMillis() }
                }
                val seconds = ((next ?: now) - now).coerceAtLeast(0) / 1000
                val status = when {
                    next != null -> "下次 %02d:%02d".format(seconds / 60, seconds % 60)
                    r.state == State.SWIPED -> "已划掉 · 暂停提醒"
                    r.test -> "请在通知栏确认"
                    else -> "暂停提醒"
                }
                NgText("已提醒 ${r.remindCount} 次 · $status", muted = true)
                if (expanded && !r.test) Row {
                    NgLink("忽略此会话") { ignore = false }
                    NgLink("永久忽略应用") { ignore = true }
                }
            }
        }
    }
}

@Composable fun History(g: Guard, apps: List<MonitoredApp>, active: Boolean) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var term by rememberSaveable { mutableStateOf("") }
    var pkg by rememberSaveable { mutableStateOf<String?>(null) }
    var start by rememberSaveable { mutableStateOf<Long?>(null) }
    var end by rememberSaveable { mutableStateOf<Long?>(null) }
    var filters by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(60) }
    fun pick(day: Long?, change: (Long) -> Unit) {
        val d = day?.let(LocalDate::ofEpochDay) ?: LocalDate.now()
        DatePickerDialog(context, { _, y, m, n -> change(LocalDate.of(y, m + 1, n).toEpochDay()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }
    val records by remember(term, tab, pkg, start, end, limit) {
        val zone = ZoneId.systemDefault()
        val clean = term.trim()
        val phrase = clean.replace('"', ' ').trim().ifEmpty { "_" }
        g.dao.history(if (tab == 0) State.ACKED else State.EXPIRED, pkg,
            start?.let { LocalDate.ofEpochDay(it).atStartOfDay(zone).toInstant().toEpochMilli() } ?: 0L,
            end?.let { LocalDate.ofEpochDay(it + 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1 } ?: Long.MAX_VALUE,
            clean, "\"$phrase\"", limit)
    }.collectAsStateWithLifecycle(emptyList())
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    BackHandler(active && filters) { filters = false }
    NgPage("历史", action = {
        NgLink(if (filters) "收起" else "筛选") {
            filters = !filters
            if (filters && list.canScrollBackward) scope.launch { list.animateScrollToItem(0) }
        }
    }, listState = list) {
        item { NgTabs(listOf("已确认", "已过期"), tab) { tab = it } }
        item {
            Column {
                NgField("搜索应用、联系人或正文", term) { term = it.take(128) }
                NgExpand(filters) {
                    NgCard(Modifier.padding(top = 12.dp)) {
                        NgChoice("应用", pkg, listOf(null) + apps.map { it.pkg },
                            { key -> apps.find { it.pkg == key }?.label ?: "全部" }) { pkg = it }
                        NgRow("开始日期", start?.let { LocalDate.ofEpochDay(it).toString() } ?: "不限") { pick(start) { start = it } }
                        NgRow("结束日期", end?.let { LocalDate.ofEpochDay(it).toString() } ?: "不限") { pick(end) { end = it } }
                        NgLink("清除筛选") { start = null; end = null; pkg = null }
                    }
                }
            }
        }
        if (records.isEmpty()) item { NgCard { NgRow("没有匹配的记录") } }
        items(records, key = { it.id }) { MessageCard(g, it) }
        if (records.size == limit) item { NgLink("加载更多") { limit += 60 } }
    }
}
