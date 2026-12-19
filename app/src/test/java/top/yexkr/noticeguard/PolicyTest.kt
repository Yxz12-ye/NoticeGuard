package top.yexkr.noticeguard

import org.junit.Assert.*
import org.junit.Test
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.engine.*
import java.time.Instant
import java.time.ZoneOffset

class PolicyTest {
    private val source = Incoming("com.tencent.mm", "微信", "first", 1000, "小周", "你好")
    private val app = MonitoredApp(source.pkg, source.label, enabled = true)
    private val unknown = source.copy(pkg = "sample.app", title = "群聊", group = true)
    private val normal = Options(quiet = false)
    private fun record(n: Incoming = source) = classify(n, Policy.TITLE, emptyList())!!
    private fun at(hm: String) = Instant.parse("2026-01-01T${hm}:00Z").toEpochMilli()

    @Test fun openingWechatOrReadingChatsNeverSuppressesReminders() {
        for (reason in listOf(8, 9)) {
            val original = record()
            val withdrawn = original.copy(state = removal(original.state, reason))
            assertEquals(State.PENDING, withdrawn.state)
            assertEquals(301000L, due(withdrawn, app, normal, 301000L))
            assertEquals(State.REMINDING, removal(State.REMINDING, reason))
        }
    }
    @Test fun clicksAndOwnDismissalAreDistinct() {
        assertEquals(State.ACKED, removal(State.PENDING, 1))
        for (reason in listOf(1, 2, 3, 8, 9, 10)) {
            assertEquals(State.REMINDING, removal(State.REMINDING, reason, own = true))
            assertEquals(State.ACKED, removal(State.ACKED, reason))
            assertEquals(State.EXPIRED, removal(State.EXPIRED, reason))
        }
    }
    @Test fun swipesRemainVisibleAndMayResume() {
        for (reason in listOf(2, 3)) {
            val r = record().copy(state = removal(State.PENDING, reason))
            assertEquals(State.SWIPED, r.state)
            assertNull(due(r, app, normal, 1000))
            assertEquals(301000L, due(r, app, normal.copy(swipe = true), 1000))
        }
    }
    @Test fun fiveUpdatesOneDeadline() {
        var r = record().copy(id = 5)
        for (i in 2..5) r = combineRecord(r, record(source.copy(text = "第$i 条", time = i * 1000L)))
        assertEquals(5L, r.id)
        assertEquals(5, r.msgCount)
        assertEquals(5, r.body.lines().size)
        assertEquals(5000L, r.updatedAt)
        assertEquals(301000L, due(r, app, normal, 5000))
        assertEquals(1, combineRecord(r.copy(state = State.ACKED), record()).msgCount)
        assertEquals(6, combineRecord(r, record(source.copy(key = "second"))).msgCount)
    }
    @Test fun exponentialBackoffIsBounded() {
        assertEquals(listOf(5,10,20,30,30), (0..4).map { delayMinutes(5,it,true) })
        assertEquals(30, delayMinutes(1,Int.MAX_VALUE,true))
        assertEquals(3, delayMinutes(3,100,false))
    }
    @Test fun midnightAndDaytimeUseHalfOpenIntervals() {
        val o = Options()
        assertNull(quietUntil(at("22:59"), o, ZoneOffset.UTC))
        assertEquals(at("07:00") + DAY, quietUntil(at("23:00"), o, ZoneOffset.UTC))
        assertEquals(at("07:00"), quietUntil(at("06:59"), o, ZoneOffset.UTC))
        assertNull(quietUntil(at("07:00"), o, ZoneOffset.UTC))
        assertEquals(at("14:00"), quietUntil(at("12:00"), o.copy(start = 720, end = 840), ZoneOffset.UTC))
        assertNull(quietUntil(at("12:00"), o.copy(start = 720, end = 720), ZoneOffset.UTC))
    }
    @Test fun overridesAndExpiry() {
        assertEquals(901000L, due(record(), app.copy(minutes = 15), normal, 1000))
        assertNull(due(record(), app.copy(enabled = false), normal, 1000))
        assertEquals(1000 + DAY, deadline(record(), normal))
        assertNull(deadline(record(), normal.copy(timeout = false, retention = 0)))
    }
    @Test fun allFallbacksAndContactIsolation() {
        val alias = Contact(unknown.pkg, "群聊", "错误别名")
        val a = classify(unknown, Policy.TITLE, emptyList(), listOf(alias))!!
        assertEquals("群聊", a.name)
        assertNull(a.alias)
        val b = classify(unknown, Policy.MERGE, emptyList())!!
        assertEquals("未知发送人", b.name)
        assertEquals(2, combineRecord(b, b.copy(notifyKey = "another")).msgCount)
        assertEquals(State.EXPIRED, classify(unknown, Policy.ARCHIVE, emptyList())!!.state)
        assertNull(classify(unknown, Policy.DROP, emptyList()))
    }
    @Test fun senderPrecedenceAndRules() {
        val n = unknown.copy(text = "李姐：请确认")
        assertEquals("李姐", n.sender())
        assertEquals("张姐", n.copy(person = "张姐").sender())
        assertEquals("小周", source.sender())
        val contact = Contact(n.pkg, "李姐", "负责人")
        val include = Rule(kind = Kind.INCLUDE, pattern = "确认", pkg = n.pkg)
        val exclude = Rule(kind = Kind.EXCLUDE, pattern = "请", contact = "李姐")
        val r = classify(n, Policy.DROP, listOf(include), listOf(contact))!!
        assertEquals("负责人", r.name)
        assertEquals(State.EXPIRED, classify(n,Policy.TITLE,listOf(include,exclude))!!.state)
        assertEquals(State.PENDING, classify(source,Policy.TITLE,listOf(include))!!.state)
        assertNull(classify(n,Policy.TITLE,listOf(Rule(kind = Kind.IGNORE_CONVERSATION, pattern = "群聊"))))
    }
    @Test fun messageCountersFoldAcrossAppsWithoutMatchingOtherNicknames() {
        val chat = source.copy(pkg = "example.chat", label = "聊天")
        val contact = Contact(chat.pkg, "小周", "同事")
        for (title in listOf("小周(3条新消息)", "小周(3条新消息)(2)", "小周（ 12 条新消息 ） （2）",
            "小周(还有2个信息)", "[小周]（还有 3 条新消息）", "小周 (99+条消息)")) {
            val n = chat.copy(title = title, summary = true, text = "时间：下午三点")
            val r = classify(n, Policy.TITLE, emptyList(), listOf(contact), Handling.ARCHIVE)!!
            assertEquals(State.PENDING, r.state)
            assertEquals("同事", r.name)
            assertEquals("小周", r.conversation)
            assertEquals(title, r.title)
            assertEquals("小周", chat.copy(person = title).sender())
            assertEquals("小周", chat.copy(group = true, text = "$title：你好").sender())
            assertEquals("小周", source.copy(title = title).sender())
            assertEquals(State.EXPIRED, classify(n, Policy.TITLE, emptyList(), listOf(contact.copy(handling = Handling.ARCHIVE)))!!.state)
        }
        for (other in listOf("小周老师", "小周(2)", "小周(工作)", "小周(还有2个信息)老师")) {
            assertEquals(other, chat.copy(person = other).sender())
            assertEquals(State.EXPIRED, classify(chat.copy(title = other), Policy.TITLE, emptyList(), listOf(contact), Handling.ARCHIVE)!!.state)
        }
        assertEquals("小周(2)", chat.copy(person = "小周(2)(3条新消息)(2)").sender())
        assertNull(chat.copy(title = "聊天(还有2条消息)", summary = true).sender())
        assertNull(chat.copy(title = "小周(3条新消息)(2)", group = true).sender())
        assertEquals("小周", classify(chat, Policy.TITLE, emptyList(), listOf(contact), Handling.ARCHIVE)!!.sender)
    }

    @Test fun contactExceptionsAreScopedAndRespectExistingPolicies() {
        val contact = Contact(source.pkg, "小周")
        val other = source.copy(pkg = "com.tencent.mobileqq")
        fun result(n: Incoming, unmatched: Handling, rule: Contact = contact, rules: List<Rule> = emptyList()) =
            classify(n, Policy.TITLE, rules, listOf(rule), unmatched)?.state
        assertEquals(State.PENDING, result(source, Handling.IGNORE))
        assertEquals(State.PENDING, result(source, Handling.ARCHIVE))
        assertEquals(State.EXPIRED, result(other, Handling.ARCHIVE))
        assertNull(result(other, Handling.IGNORE))
        assertEquals(State.PENDING, result(other, Handling.REMIND))
        assertNull(result(source, Handling.REMIND, contact.copy(handling = Handling.IGNORE)))
        assertEquals(State.EXPIRED, result(source, Handling.REMIND, contact.copy(handling = Handling.ARCHIVE)))
        assertEquals(State.EXPIRED, result(source, Handling.ARCHIVE, contact.copy(handling = null)))
        assertEquals(State.EXPIRED, result(unknown, Handling.ARCHIVE))
        assertNull(result(unknown, Handling.IGNORE))
        assertNull(classify(unknown, Policy.DROP, emptyList(), listOf(contact)))
        val exclude = Rule(kind = Kind.EXCLUDE, pattern = "你好")
        assertEquals(State.EXPIRED, result(source, Handling.IGNORE, rules = listOf(exclude)))
        assertNull(result(source, Handling.REMIND, rules = listOf(Rule(kind = Kind.IGNORE_APP, pattern = source.pkg))))
    }

    @Test fun contactPreferencesInheritEachSettingIndependently() {
        val parent = app.copy(minutes = 3, mode = Mode.VIBRATE, bypass = true, backoff = true)
        val contact = Contact(app.pkg, "小周", minutes = 1, bypass = false, backoff = false, delivery = Delivery.UPDATE)
        val effective = parent.withOverrides(contact)
        assertEquals(Mode.VIBRATE, effective.mode)
        assertEquals(Delivery.UPDATE, effective.delivery)
        assertFalse(effective.bypass)
        assertEquals(61000L, due(record().copy(remindCount = 2), effective, normal.copy(backoff = true), 1000))
        assertEquals(721000L, due(record().copy(remindCount = 2), parent, normal, 1000))
        assertEquals(parent, parent.withOverrides(null))
        assertEquals(parent, parent.withOverrides(contact.copy(pkg = "other")))
    }

    @Test fun skippedAndFailedChecksDoNotPass() {
        for (state in Step.entries) {
            assertEquals(Step.SKIPPED, transition(state, skip = true, verified = true))
            assertEquals(Step.DONE, transition(state, skip = false, verified = true))
            assertNotEquals(Step.DONE, transition(state, skip = false, verified = false))
        }
    }
    @Test fun midnightDeferralAndBypass() {
        val local = java.time.LocalDate.of(2026, 1, 1)
        fun epoch(hour: Int, minute: Int) = local.atTime(hour, minute).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val r = record().copy(postAt = epoch(22, 55))
        val o = Options()
        assertEquals(epoch(7, 0) + DAY, due(r, app, o, r.postAt))
        assertEquals(epoch(23, 0), due(r, app.copy(bypass = true), o, r.postAt))
        assertEquals(epoch(23, 0), due(r, app.withOverrides(Contact(app.pkg, "小周", bypass = true)), o, r.postAt))
        assertNull(due(r.copy(state = State.ACKED), app, o, r.postAt))
    }
    @Test fun silentEffectDoesNotDisableNewNotifications() {
        val prefs = androidx.datastore.preferences.core.preferencesOf(Settings.mode to Mode.SILENT.name)
        assertEquals(Delivery.NEW, Settings.options(prefs).delivery)
        assertEquals(Mode.SILENT, Settings.options(prefs).mode)
    }
}
