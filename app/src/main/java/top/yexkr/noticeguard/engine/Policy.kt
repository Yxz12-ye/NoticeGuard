package top.yexkr.noticeguard.engine

import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.data.Record
import java.time.Instant
import java.time.ZoneId

const val MINUTE = 60_000L
const val DAY = 1440 * MINUTE
val intervals = listOf(1, 3, 5, 10, 15, 20, 30)

data class Options(
    val minutes: Int = 5, val backoff: Boolean = false, val quiet: Boolean = true,
    val start: Int = 23 * 60, val end: Int = 7 * 60, val passImportant: Boolean = false,
    val delivery: Delivery = Delivery.NEW, val mode: Mode = Mode.SOUND,
    val maximum: Int = 12, val timeout: Boolean = true,
    val retention: Int = 30, val swipe: Boolean = false, val policy: Policy = Policy.TITLE,
)

enum class Step { TODO, SKIPPED, DONE }
fun transition(previous: Step, skip: Boolean, verified: Boolean): Step = when {
    skip -> Step.SKIPPED
    verified -> Step.DONE
    previous == Step.SKIPPED -> previous
    else -> Step.TODO
}

fun removal(state: State, reason: Int, own: Boolean = false): State {
    if (own || state == State.ACKED || state == State.EXPIRED) return state
    return when (reason) {
        1 -> State.ACKED // NotificationListenerService.REASON_CLICK
        2, 3 -> State.SWIPED // CANCEL / CANCEL_ALL, never APP_CANCEL (8) or APP_CANCEL_ALL (9)
        else -> state
    }
}

fun delayMinutes(base: Int, count: Int, backoff: Boolean): Int =
    if (backoff) (base shl count.coerceIn(0, 5)).coerceAtMost(30) else base

fun quietUntil(time: Long, options: Options, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val (start, end) = options.start to options.end
    if (!options.quiet || start == end) return null
    val local = Instant.ofEpochMilli(time).atZone(zone)
    val minute = local.hour * 60 + local.minute
    val inside = if (start < end) minute in start until end else minute >= start || minute < end
    if (!inside) return null
    val date = if (minute >= end) local.toLocalDate().plusDays(1) else local.toLocalDate()
    return date.atTime(end / 60, end % 60).atZone(zone).toInstant().toEpochMilli()
}

fun deadline(r: Record, o: Options): Long? = listOfNotNull(
    if (o.timeout) r.postAt + DAY else null,
    if (o.retention > 0) r.updatedAt + o.retention * DAY else null,
).minOrNull()

/** Recompute from the last real alert, never from a refresh or a foreground-app signal. */
fun due(r: Record, app: MonitoredApp?, o: Options, now: Long): Long? {
    if (r.state == State.ACKED || r.state == State.EXPIRED) return null
    if (r.test) return if (r.remindCount == 0) r.postAt else null
    if (app?.enabled != true || (r.state == State.SWIPED && !o.swipe)) return null
    val next = (r.lastRemindAt ?: r.postAt) + MINUTE * delayMinutes(app.minutes ?: o.minutes, r.remindCount, o.backoff)
    if (app.bypass || (r.important && o.passImportant)) return next
    return quietUntil(maxOf(next, now), o) ?: next
}

data class Incoming(
    val pkg: String, val label: String, val key: String, val time: Long,
    val title: String, val text: String, val bigText: String = "", val person: String? = null,
    val conversation: String? = null, val group: Boolean = false, val summary: Boolean = false,
    val test: Boolean = false,
)

enum class ContactMode { OFF, ALLOW, BLOCK }

val chatApps = setOf("com.tencent.mm", "com.tencent.mobileqq")
private val prefix = Regex("^([^:：\\n]{1,40})[:：]\\s*(.+)")
// A numeric suffix like (2) is part of the counter only after an explicit message count.
private val messageCount = Regex(
    """[(（]\s*(?:还有\s*)?[0-9]+\+?\s*[个条]\s*新?(?:消息|信息)\s*[)）](?:\s*[(（]\s*[0-9]+\s*[)）])?$"""
)

private fun String.withoutMessageCount(): String {
    val match = messageCount.find(this) ?: return this
    return take(match.range.first).trimEnd().removeSurrounding("[", "]").trim()
}

fun Incoming.sender(): String? {
    person?.trim()?.withoutMessageCount()?.takeIf { it.isNotEmpty() }?.let { return it }
    val rawTitle = title.trim()
    val titleName = rawTitle.withoutMessageCount().takeIf { !group && it.isNotEmpty() && it != label }
    if (titleName != null && titleName != rawTitle) return titleName
    prefix.find(text)?.groupValues?.get(1)?.trim()?.let { raw ->
        val name = raw.withoutMessageCount()
        if (name.isNotEmpty() && (group || pkg in chatApps || name != raw)) return name
    }
    return titleName?.takeIf { !summary && pkg in chatApps }
}

fun classify(n: Incoming, policy: Policy, rules: List<Rule>, mode: ContactMode = ContactMode.OFF): Record? {
    val appRules = rules.filter { it.pkg == null || it.pkg == n.pkg }
    // Some apps expose only a plain title on the first message and add the count later.
    val sender = n.sender() ?: n.title.trim().takeIf { title ->
        mode != ContactMode.OFF && !n.group && !n.summary && title.isNotEmpty() && title != n.label &&
            appRules.any { it.kind == Kind.CONTACT && it.pattern == title }
    }
    if (sender == null && policy == Policy.DROP) return null
    val merge = sender == null && policy == Policy.MERGE
    val conversation = if (merge) "unknown:" else n.conversation ?: n.title.ifBlank { n.key }
    val conversationKey = conversation.trim().withoutMessageCount().ifEmpty { conversation }
    val scoped = appRules.filter { it.contact == null || it.contact == sender }
    if (scoped.any { it.kind == Kind.IGNORE_APP || it.kind == Kind.IGNORE_CONVERSATION && it.pattern == conversationKey }) return null
    val contacts = scoped.filter { it.kind == Kind.CONTACT && it.pattern == sender }
    val contact = contacts.firstOrNull { it.pkg != null } ?: contacts.firstOrNull()
    val content = listOf(n.title, n.text, n.bigText).joinToString("\n")
    val includes = scoped.filter { it.kind == Kind.INCLUDE }
    val filtered = when (mode) {
        ContactMode.OFF -> false
        ContactMode.ALLOW -> contact == null
        ContactMode.BLOCK -> contact != null
    }
    val archive = filtered || (sender == null && policy == Policy.ARCHIVE) ||
        scoped.any { it.kind == Kind.EXCLUDE && content.contains(it.pattern, true) } ||
        (includes.isNotEmpty() && includes.none { content.contains(it.pattern, true) })
    return Record(appPkg = n.pkg, appLabel = n.label, notifyKey = n.key, conversation = conversationKey,
        sender = sender, alias = contact?.display, isGroup = n.group, isSummary = n.summary,
        title = if (merge) "未知发送人" else n.title, text = n.text, bigText = n.bigText,
        body = n.bigText.ifBlank { n.text }, postAt = n.time, mergedUnknown = merge,
        state = if (archive) State.EXPIRED else State.PENDING, important = contact?.important == true, test = n.test)
}

fun combineRecord(old: Record?, fresh: Record, mode: ContactMode = ContactMode.OFF): Record {
    if (old == null || old.appPkg != fresh.appPkg || old.state in listOf(State.ACKED, State.EXPIRED) || fresh.state == State.EXPIRED) return fresh
    val sameTarget = when {
        old.mergedUnknown || fresh.mergedUnknown -> old.mergedUnknown && fresh.mergedUnknown
        mode != ContactMode.OFF && (old.sender != null || fresh.sender != null) -> old.sender == fresh.sender
        else -> old.notifyKey == fresh.notifyKey
    }
    if (!sameTarget) return fresh
    return fresh.copy(id = old.id, postAt = old.postAt, msgCount = old.msgCount + 1,
        body = (old.body + "\n" + fresh.body).takeLast(65536), lastRemindAt = old.lastRemindAt,
        notificationId = old.notificationId, remindCount = old.remindCount,
        state = if (old.remindCount > 0) State.REMINDING else State.PENDING)
}
