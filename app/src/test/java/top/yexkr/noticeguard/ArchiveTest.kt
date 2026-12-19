package top.yexkr.noticeguard

import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArchiveTest {
    @Test fun contactQueueFollowsSenderAcrossKeysUntilRead() = runBlocking {
        val g = InstrumentationRegistry.getInstrumentation().targetContext.guard
        val app = MonitoredApp("com.tencent.mobileqq", "QQ", true, unmatched = Handling.ARCHIVE)
        val time = System.currentTimeMillis()
        val first = Incoming(app.pkg, app.label, "first", time, "小周", "你好")
        g.dao.save(app)
        g.settings.put(Settings.quiet, false)
        g.dao.save(Contact(app.pkg, "小周", minutes = 1))
        g.posted(first.copy(key = "ignored", title = "小周老师"))
        assertTrue(g.dao.active().isEmpty())
        assertEquals(State.EXPIRED, g.dao.record(g.dao.origin("ignored")!!.recordId)!!.state)
        g.posted(first)
        val original = g.dao.active().single()
        assertEquals(time + MINUTE, original.nextRemindAt)
        val second = first.copy(key = "second", title = "小周(2条新消息)(2)", text = "在吗", time = time + 10)
        g.posted(second)
        g.posted(second, reconnect = true)
        val combined = g.dao.active().single()
        assertEquals(original.id, combined.id)
        assertEquals(original.nextRemindAt, combined.nextRemindAt)
        assertEquals(2, combined.msgCount)
        assertEquals("你好\n在吗", combined.body)
        assertEquals(original.id, g.dao.origin(second.key)!!.recordId)
        g.removed(app.pkg, first.key, time, 1)
        assertTrue(g.dao.active().isEmpty())
        g.posted(first.copy(time = time + 20))
        assertNotEquals(original.id, g.dao.active().single().id)

        g.dao.save(app.copy(unmatched = Handling.REMIND))
        g.dao.save(Contact(app.pkg, "小周", handling = Handling.ARCHIVE))
        g.posted(second.copy(time = time + 30))
        assertEquals(1, g.dao.active().single().msgCount)
        g.posted(first.copy(title = "小李", time = time + 40))
        g.posted(second.copy(title = "小李(还有3条消息)", time = time + 50))
        assertEquals(mapOf("小周" to 1, "小李" to 2), g.dao.active().associate { it.sender to it.msgCount })

        val other = MonitoredApp("example.chat", "聊天", true)
        g.dao.save(other)
        g.dao.save(Contact(other.pkg, "小周"))
        g.posted(first.copy(pkg = other.pkg, label = other.label, key = "plain"))
        g.posted(second.copy(pkg = other.pkg, label = other.label, key = "counted"))
        assertEquals(2, g.dao.active().single { it.appPkg == other.pkg }.msgCount)
        assertEquals(2, g.dao.active().count { it.sender == "小周" })
    }

    @Test fun withdrawalTickAndAcknowledgement() = runBlocking {
        val g = InstrumentationRegistry.getInstrumentation().targetContext.guard
        val pkg = "example.app"
        val start = System.currentTimeMillis()
        val n = Incoming(pkg, "来源", "key", start, "标题", "中文检索消息")
        g.settings.put(Settings.quiet, false)
        g.settings.put(Settings.hint, false)
        g.posted(n)
        assertTrue(g.dao.active().isEmpty())
        g.dao.save(MonitoredApp(pkg, "来源", true))
        g.posted(n)
        g.posted(n, reconnect = true)
        g.posted(n.copy(text = "更新", time = start + 10))
        g.removed(pkg, n.key, start + 10, 8)
        val r = g.dao.active().single()
        assertEquals(2, r.msgCount)
        assertEquals(State.PENDING, r.state)
        assertEquals(start + 5 * MINUTE, r.nextRemindAt)
        g.dao.update(r.copy(postAt = start - 6 * MINUTE))
        g.reconcile()
        assertEquals(State.REMINDING, g.dao.active().single().state)
        g.ack(setOf(r.id), Source.WIDGET)
        assertTrue(g.dao.active().isEmpty())
        for (term in listOf("检索", "更新", "中文检索消息", "")) {
            val rows = g.dao.history(State.ACKED, pkg, 0, Long.MAX_VALUE, term, "\"${term.ifEmpty { "_" }}\"", 20).first()
            assertEquals(Source.WIDGET, rows.single().ackSource)
        }
        g.posted(n.copy(time = start + 20))
        assertNotEquals(r.id, g.dao.active().single().id)
    }
    @Test fun mergedKeysSwipeClickAndDiscardPolicy() = runBlocking {
        val g = InstrumentationRegistry.getInstrumentation().targetContext.guard
        val app = MonitoredApp("sample.app", "测试应用", enabled = true, policy = Policy.MERGE)
        g.dao.save(app)
        val now = System.currentTimeMillis() - 1000
        val a = Incoming(app.pkg, app.label, "a", now, "群一", "文本")
        g.posted(a)
        g.posted(a.copy(key = "b", title = "群二"))
        assertEquals(2, g.dao.active().single().msgCount)
        g.removed(app.pkg, "a", now, 2)
        val swiped = g.dao.active().single()
        assertEquals(State.SWIPED, swiped.state)
        assertNull(swiped.nextRemindAt)
        g.removed(app.pkg, "b", now, 1)
        assertTrue(g.dao.active().isEmpty())
        assertEquals(Source.NOTIF_ACTION, g.dao.record(swiped.id)?.ackSource)
        g.dao.save(app.copy(policy = Policy.DROP))
        g.posted(a.copy(key = "c"))
        assertNull(g.dao.origin("c"))
    }
    @Test fun retryingTestMessageDeliversAgainAndNeedsExplicitAck() = runBlocking {
        val g = InstrumentationRegistry.getInstrumentation().targetContext.guard
        val now = System.currentTimeMillis() - 1000
        val sample = Incoming(g.packageName, "守卫", "self", now, "测试", "消息", person = "测试", test = true)
        g.posted(sample)
        assertEquals(State.REMINDING, g.dao.active().single().state)
        assertNotEquals(Step.DONE, Settings.steps(g.settings.data.first())[6])
        g.posted(sample.copy(time = now + 1))
        val r = g.dao.active().single()
        assertEquals(now + 1, r.postAt)
        assertEquals(1, r.remindCount)
        val reminder = g.alerts.manager.activeNotifications.single { it.tag == r.id.toString() }
        reminder.notification.contentIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        withTimeout(5000) { while (Settings.steps(g.settings.data.first())[6] != Step.DONE) delay(10) }
        assertTrue(g.dao.active().isEmpty())
        assertEquals(Step.DONE, Settings.steps(g.settings.data.first())[6])
    }

    @Test fun freshIdsReplaceOnlyThePreviousRoundAndReadClearsTheLatest() = runBlocking {
        val g = InstrumentationRegistry.getInstrumentation().targetContext.guard
        val app = MonitoredApp("sample.app", "测试应用", enabled = true)
        g.dao.save(app)
        g.settings.put(Settings.quiet, false)
        val time = System.currentTimeMillis() - 6 * MINUTE
        val n = Incoming(app.pkg, app.label, "first", time, "新消息", "内容", person = "小周")
        g.posted(n)
        val r = g.dao.active().single()
        fun notifications() = g.alerts.manager.activeNotifications.filter { it.tag == r.id.toString() }
        val first = notifications().single()
        assertEquals(r.notificationId, first.id)
        g.posted(n.copy(key = "another", person = "小李"))
        val other = g.dao.active().single { it.id != r.id }
        g.removed(n.pkg, n.key, time, 8)
        g.posted(n.copy(time = time + 1000, text = "追加内容"))
        assertEquals(first.id, notifications().single().id)
        val updated = g.dao.record(r.id)!!
        assertEquals(first.id, updated.notificationId)
        g.dao.update(updated.copy(lastRemindAt = time))
        g.reconcile()
        val second = notifications().single()
        assertNotEquals(first.id, second.id)
        assertEquals("已读", second.notification.actions.single().title.toString())
        assertEquals(second.notification.actions.single().actionIntent, second.notification.contentIntent)
        assertTrue(shadowOf(g.alerts.ongoing(2).contentIntent).isActivity)
        assertEquals(2, g.dao.record(r.id)!!.remindCount)
        g.alerts.manager.cancel(second.tag, second.id)
        assertEquals(State.REMINDING, g.dao.record(r.id)!!.state)
        g.dao.update(g.dao.record(r.id)!!.copy(lastRemindAt = time))
        g.reconcile()
        assertNotEquals(second.id, notifications().single().id)
        notifications().single().notification.contentIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        withTimeout(5000) {
            while (g.dao.record(r.id)?.state != State.ACKED || notifications().isNotEmpty()) delay(10)
        }
        assertEquals(Source.NOTIF_ACTION, g.dao.record(r.id)?.ackSource)
        assertEquals(other.id, g.dao.active().single().id)
        assertTrue(g.alerts.manager.activeNotifications.any { it.tag == other.id.toString() })
        g.ack(null, Source.APP_LIST)
        assertTrue(g.alerts.manager.activeNotifications.none { it.tag != null })
    }

    @Test fun legacySilenceAndPerAppOverrides() = runBlocking {
        val g = InstrumentationRegistry.getInstrumentation().targetContext.guard
        val app = MonitoredApp("sample.app", "测试应用", enabled = true)
        val time = System.currentTimeMillis() - 6 * MINUTE
        g.settings.put(Settings.quiet, false)
        g.settings.put(androidx.datastore.preferences.core.stringPreferencesKey("mode"), "SILENT")
        g.dao.save(app)
        g.posted(Incoming(app.pkg, app.label, "test", time, "新消息", "内容", person = "小周"))
        val r = g.dao.active().single()
        fun posted() = g.alerts.manager.activeNotifications.filter { it.tag == r.id.toString() }
        assertTrue(posted().isEmpty())
        suspend fun tick() {
            g.dao.update(g.dao.record(r.id)!!.copy(lastRemindAt = time))
            g.reconcile()
        }
        g.dao.save(app.copy(delivery = Delivery.NEW, mode = Mode.SOUND_ONLY))
        tick()
        val id = posted().single().id
        val channel = g.alerts.manager.getNotificationChannel(posted().single().notification.channelId)
        assertNotNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        g.dao.save(app.copy(delivery = Delivery.UPDATE))
        tick()
        assertEquals(id, posted().single().id)
        g.dao.save(app)
        g.reconcile()
        assertTrue(posted().isEmpty())
        g.settings.put(Settings.delivery, Delivery.NEW.name)
        tick()
        val silent = posted().single()
        assertNotEquals(id, silent.id)
        val silentChannel = g.alerts.manager.getNotificationChannel(silent.notification.channelId)
        assertNull(silentChannel.sound)
        assertFalse(silentChannel.shouldVibrate())
    }
}
