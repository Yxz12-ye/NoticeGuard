package top.yexkr.noticeguard

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArchiveTest {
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
        g.ack(setOf(r.id), Source.NOTIF_ACTION)
        assertEquals(Step.DONE, Settings.steps(g.settings.data.first())[6])
    }
}
