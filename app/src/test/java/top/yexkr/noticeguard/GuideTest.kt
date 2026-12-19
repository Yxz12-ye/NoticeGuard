package top.yexkr.noticeguard

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuideTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun skipAllThenReopen() {
        with(ui) {
            waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("通知撤回，消息还在").assertExists()
            repeat(7) { onNodeWithText("跳过").performClick() }
            onNodeWithText("选择要守护的应用").assertExists()
            onNodeWithText("历史").performClick()
            onNodeWithText("没有匹配的记录").assertExists()
            onNodeWithText("设置").performClick()
            onNodeWithText("应用白名单").performClick()
            onNodeWithText("只显示发过通知的应用").assertExists()
            onNodeWithText("‹ 返回").performClick()
            onNodeWithText("待确认").performClick()
            onNodeWithText("项设置待完成", substring = true).performClick()
            onNodeWithText("下一步").assertExists()
        }
    }
}
