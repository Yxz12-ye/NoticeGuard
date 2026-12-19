package top.yexkr.noticeguard

import org.junit.Assert.*
import org.junit.Test
import top.yexkr.noticeguard.data.*
import top.yexkr.noticeguard.ui.design.Screen

class NavigationTest {
    @Test fun tabOrderAndBackStackDetermineSlideDirection() {
        val inbox = Screen(0, "", -1)
        val history = inbox.copy(tab = 1)
        val settings = inbox.copy(tab = 2)
        val guide = settings.copy(step = 5)
        fun checkPair(from: Screen, to: Screen) {
            assertTrue(from.forwardTo(to))
            assertFalse(to.forwardTo(from))
        }
        checkPair(inbox, history)
        checkPair(history, settings)
        checkPair(inbox, settings)
        checkPair(settings, settings.copy(page = "apps"))
        checkPair(guide, guide.copy(page = "apps"))
        checkPair(guide, guide.copy(step = 6))
        checkPair(settings, settings.copy(step = 0))
        assertTrue(guide.copy(step = 6).forwardTo(inbox))
    }

    @Test fun catalogKeepsOverridesAndHiddenSelectionsWithoutOfferingStaleCandidates() {
        val installed = AppCatalog(listOf(InstalledApp("chat.app", "聊天", false)))
        val chat = MonitoredApp("chat.app", "旧名字", true, minutes = 10, enabledAt = 42)
        val hidden = MonitoredApp("hidden.app", "不可见", true)
        val saved = listOf(chat, hidden, MonitoredApp("old.app", "旧候选"))
        assertEquals(listOf(chat.copy(label = "聊天")), installed.choices(saved, false, " CHAT "))
        assertEquals(1, installed.choices(saved, false, "").size)
        assertEquals(2, installed.choices(saved, true, "").size)
        assertEquals(hidden, AppCatalog(emptyList()).choices(saved, true, "不可见").single())
        assertTrue(installed.choices(saved, false, "不存在").isEmpty())
        assertFalse(installed.noUserApps)
    }
}
