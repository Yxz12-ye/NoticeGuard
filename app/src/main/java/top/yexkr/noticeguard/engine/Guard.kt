package top.yexkr.noticeguard.engine

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.data.Record
import top.yexkr.noticeguard.widget.refreshWidgets

val Context.guard get() = applicationContext as Guard

class Guard : Application() {
    private val db by lazy { Room.databaseBuilder(this, GuardDb::class.java, "guard.db")
        .addMigrations(GuardDb.upgrade, GuardDb.reminderOptions).build() }
    val dao get() = db.dao()
    val settings by lazy { Settings(this) }
    val alerts by lazy { Alerts(this) }
    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var widgetJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        alerts.channels()
        // A single writer preserves callback order even if the source immediately cancels.
        scope.launch {
            for (action in work) try { action() } catch (e: Exception) {
                Log.e("Guard", "操作失败：${e.javaClass.simpleName}")
            }
        }
    }

    fun submit(action: suspend Guard.() -> Unit = { reconcile() }) {
        work.trySend { action() }.getOrThrow()
    }

    fun updateApp(app: MonitoredApp, change: MonitoredApp.() -> MonitoredApp) = submit {
        // A delayed settings result must never undo a more recent switch or override.
        val current = dao.app(app.pkg) ?: MonitoredApp(app.pkg, app.label)
        dao.save(current.copy(label = app.label).change())
        settings.step(5, Step.DONE)
        reconcile()
    }

    fun setAppEnabled(app: MonitoredApp, active: Boolean) = updateApp(app) {
        copy(enabled = active, enabledAt = if (active) enabledAt ?: System.currentTimeMillis() else null)
    }

    suspend fun posted(n: Incoming, reconnect: Boolean = false) {
        val prefs = settings.data.first()
        val app = dao.app(n.pkg) ?: MonitoredApp(n.pkg, n.label)
        if (!n.test && (!app.enabled || n.time < (app.enabledAt ?: 0))) return
        val previous = dao.origin(n.key)
        if (previous != null && (previous.posted > n.time || reconnect && previous.posted == n.time)) return
        val policy = app.policy ?: Settings.options(prefs).policy
        val fresh = if (n.test) classify(n, policy, emptyList()) else
            classify(n, policy, dao.rules().first(), dao.contacts(n.pkg).first(), app.unmatched)
        if (fresh == null) return
        val old = when {
            fresh.state == State.EXPIRED -> null
            fresh.mergedUnknown -> dao.unknown(n.pkg)
            !n.test && fresh.sender != null -> dao.activeContact(n.pkg, fresh.sender)
            else -> previous?.let { dao.record(it.recordId) }
        }
        // A retried self-test must traverse the delivery path again, even with the same system key.
        val record = if (n.test && old?.test == true && old.state == State.REMINDING)
            fresh.copy(id = old.id, notificationId = old.notificationId) else combineRecord(old, fresh)
        db.withTransaction {
            val id = if (record.id == 0L) dao.insert(record) else record.id.also { dao.update(record) }
            dao.link(Origin(n.key, id, n.time))
            logEvent(n.pkg, null, record.state.name)
        }
        if (!n.test && app.unmatched == Handling.REMIND && fresh.sender == null && app.policy == null && prefs[Settings.policy] == null &&
            prefs[Settings.hint] != false && alerts.hint()) settings.put(Settings.hint, false)
        if (n.test) alerts.cancelSample()
        reconcile()
    }

    suspend fun removed(pkg: String, key: String, posted: Long, reason: Int) {
        val origin = dao.origin(key) ?: return
        if (posted < origin.posted) return
        val r = dao.record(origin.recordId) ?: return
        val next = removal(r.state, reason)
        db.withTransaction {
            // Preserve the mapping on source withdrawal so a repost still coalesces.
            if (next != r.state) {
                if (next == State.ACKED) mark(r, Source.NOTIF_ACTION)
                else dao.update(r.copy(state = next))
            }
            logEvent(pkg, reason, next.name)
        }
        if (next != r.state) {
            alerts.cancel(r)
            reconcile()
        }
    }

    private suspend fun logEvent(pkg: String, reason: Int?, decision: String) {
        dao.log(Event(time = System.currentTimeMillis(), pkg = pkg, reason = reason, decision = decision))
        dao.trim()
    }

    private suspend fun mark(r: Record, source: Source) {
        dao.update(r.copy(state = State.ACKED, ackSource = source, ackAt = System.currentTimeMillis(), nextRemindAt = null))
    }

    suspend fun ack(ids: Set<Long>?, source: Source) {
        val targets = dao.active().filter { ids == null || it.id in ids }
        db.withTransaction { targets.forEach { mark(it, source) } }
        targets.forEach(alerts::cancel)
        if (targets.any { it.test && it.remindCount > 0 }) settings.step(6, Step.DONE)
        reconcile()
    }

    suspend fun ignore(r: Record, entireApp: Boolean) {
        val targets = dao.active().filter { it.appPkg == r.appPkg && (entireApp || it.conversation == r.conversation) }
        db.withTransaction {
            dao.add(Rule(kind = if (entireApp) Kind.IGNORE_APP else Kind.IGNORE_CONVERSATION,
                pkg = r.appPkg, pattern = if (entireApp) r.appPkg else r.conversation))
            targets.forEach { dao.update(it.copy(state = State.EXPIRED, nextRemindAt = null)) }
        }
        targets.forEach(alerts::cancel)
        reconcile()
    }

    suspend fun reconcile() {
        val now = System.currentTimeMillis()
        val o = settings.options.first()
        val apps = dao.apps().first().associateBy { it.pkg }
        val active = dao.active()
        val contacts = if (active.isEmpty()) emptyMap() else dao.allContacts().associateBy { it.pkg to it.sender }
        val keep = mutableListOf<Record>()
        val times = mutableListOf<Long>()
        for (r in active) {
            val contact = r.sender?.let { contacts[r.appPkg to it] }
            val app = apps[r.appPkg]?.withOverrides(contact)
            val expiry = deadline(r, o)
            val next = due(r, app, o, now)
            val capped = o.maximum > 0 && r.remindCount >= o.maximum
            if ((expiry != null && now >= expiry) || (capped && (next == null || next <= now))) {
                dao.update(r.copy(state = State.EXPIRED, nextRemindAt = null))
                alerts.cancel(r)
                continue
            }
            val delivery = if (r.test) Delivery.NEW else app?.delivery ?: o.delivery
            val mode = if (r.test) Mode.VIBRATE else app?.mode ?: o.mode
            if (!r.test && (next == null || delivery == Delivery.SUMMARY)) alerts.cancel(r)
            var updated = r.copy(nextRemindAt = next)
            if (next != null && next <= now) {
                val notificationId = if (delivery == Delivery.SUMMARY) r.notificationId
                    else alerts.remind(r, app, mode, delivery)
                val delivered = if (delivery == Delivery.SUMMARY) alerts.allowed() else notificationId != null
                if (delivered) {
                    val sent = r.copy(state = if (r.state == State.SWIPED) State.SWIPED else State.REMINDING,
                        notificationId = notificationId, lastRemindAt = now, remindCount = r.remindCount + 1)
                    updated = sent.copy(nextRemindAt = due(sent, app, o, now))
                } else updated = r.copy(nextRemindAt = null) // resume on permission change; no busy loop
            }
            if (updated != r) dao.update(updated)
            keep += updated
            updated.nextRemindAt?.let(times::add)
            expiry?.let(times::add)
        }
        if (o.retention > 0) {
            dao.purge(now - o.retention * DAY)
            dao.oldest()?.let { times += it + o.retention * DAY }
        }
        alerts.schedule(times.minOrNull())
        alerts.summary(keep.size)
        widgetJob?.cancel()
        widgetJob = scope.launch {
            delay(150)
            try { refreshWidgets(this@Guard) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Guard", "小组件刷新失败：${e.javaClass.simpleName}") }
        }
    }
}
