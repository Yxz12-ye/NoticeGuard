package top.yexkr.noticeguard

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PermissionInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBuild
import top.yexkr.noticeguard.data.APP_LIST_PERMISSION
import top.yexkr.noticeguard.data.MonitoredApp
import top.yexkr.noticeguard.data.Settings
import top.yexkr.noticeguard.data.Handling
import top.yexkr.noticeguard.engine.Incoming
import top.yexkr.noticeguard.engine.Step
import top.yexkr.noticeguard.engine.guard

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuideTest {
    // Reset the process-wide preferences before the activity chooses its start screen.
    @get:Rule(order = 0) val freshInstall = object : ExternalResource() {
        override fun before() = runBlocking {
            val settings = RuntimeEnvironment.getApplication().guard.settings
            settings.put(Settings.entered, false)
            settings.put(Settings.onboarding, List(7) { Step.TODO }.joinToString(","))
            repeat(3) { settings.put(Settings.background(it), false) }
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @Test fun skipAllThenReopen() {
        with(ui) {
            waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("通知撤回，消息还在").assertExists()
            repeat(7) { onNodeWithText("跳过").performClick() }
            onNodeWithText("选择要守护的应用").assertExists()
            onNodeWithText("历史").performClick()
            onNodeWithText("没有匹配的记录").assertExists()
            onNodeWithText("筛选").performClick()
            onNodeWithText("开始日期").assertExists()
            onNodeWithText("设置").performClick()
            onNodeWithText("历史").performClick()
            onNodeWithText("开始日期").assertExists()
            runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            onNodeWithText("开始日期").assertDoesNotExist()
            onNodeWithText("筛选").performClick()
            onNodeWithText("收起").performClick()
            onNodeWithText("开始日期").assertDoesNotExist()
            onNodeWithText("设置").performClick()
            onNodeWithText("应用白名单").performClick()
            onNodeWithText("已安装").assertExists()
            onNodeWithText("‹ 返回").performClick()
            onNodeWithText("待确认").performClick()
            onNodeWithText("项设置待完成", substring = true).performClick()
            onNodeWithText("下一步").assertExists()
        }
    }

    @Test fun permissionStepsAndBack(): Unit = with(ui) {
        waitUntil(10000) { onAllNodesWithText("下一步").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("下一步").performClick()
        onNodeWithText("通知消失，消息仍在").assertExists()
        onNodeWithText("下一步").performClick()
        onNodeWithText("在通知栏直接确认").assertExists()
        onNodeWithText("‹ 返回").performClick()
        onNodeWithText("通知消失，消息仍在").assertExists()
        onNodeWithText("已开启", substring = true).assertDoesNotExist()
    }

    @Test fun vendorSettingsAreRecordedIndividually(): Unit = with(ui) {
        ShadowBuild.setManufacturer("Xiaomi")
        activityRule.scenario.recreate()
        waitUntil(10000) { onAllNodesWithText("下一步").fetchSemanticsNodes().isNotEmpty() }
        repeat(3) { onNodeWithText("下一步").performClick() }
        onNodeWithText("我已完成", substring = true).assertDoesNotExist()
        val rows = listOf("后台自启动", "省电策略", "最近任务上锁")
        rows.forEach { title ->
            onNodeWithText(title).performScrollTo().assertIsDisplayed().assert(hasStateDescription("待设置")).performClick()
            waitUntil(timeoutMillis = 5000, conditionDescription = title) {
                onAllNodes(hasText(title) and hasStateDescription("已处理")).fetchSemanticsNodes().isNotEmpty()
            }
        }
        onNodeWithText("‹ 返回").performClick()
        onNodeWithText("下一步").performClick()
        repeat(4) { onNodeWithText("跳过").performClick() }
        onNodeWithText("设置").performClick()
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("后台自启动"))
        rows.forEach { onNodeWithText(it).assert(hasStateDescription("已处理")).assertHasClickAction() }
        onNodeWithText("我已完成", substring = true).assertDoesNotExist()
        onNodeWithText("已开启", substring = true).assertDoesNotExist()
    }

    @Test fun pickInstalledAppBeforeFirstNotification(): Unit = with(ui) {
        val g = activity.guard
        val pkg = "example.chat"
        val pm = shadowOf(g.packageManager)
        fun install(name: String, label: String) {
            pm.installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply { packageName = name; nonLocalizedLabel = label }
            })
        }
        waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
        repeat(5) { onNodeWithText("跳过").performClick() }
        onNodeWithText("选择要守护的应用").performScrollTo().performClick()
        waitUntil(10000) { onAllNodesWithText("重新读取").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("去设置").assertHasClickAction()
        install(pkg, "聊天助手")
        install("example.other", "其他应用")
        onNodeWithText("重新读取").performScrollTo().performClick()
        waitUntil(10000) { onAllNodesWithText("聊天助手").fetchSemanticsNodes().isNotEmpty() }
        onNode(hasSetTextAction()).performTextInput("不存在的应用")
        onNodeWithText("没有匹配的应用").assertExists()
        onNodeWithText("去设置").assertDoesNotExist()
        onNode(hasSetTextAction()).performTextReplacement("聊天")
        onNodeWithText("其他应用").assertDoesNotExist()
        onNodeWithText("聊天助手").performScrollTo().performClick()
        onNodeWithText("未启用，设置将在启用后生效").assertExists()
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("穿透免打扰"))
        onNodeWithText("穿透免打扰").performScrollTo().performClick()
        waitUntil(10000) { runBlocking { g.dao.app(pkg)?.bypass == true } }
        runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        onNodeWithText("其他应用").assertDoesNotExist()
        onNodeWithContentDescription("启用聊天助手守护").assertIsOff().performClick()
        waitUntil(10000) { onAllNodesWithText("已启用 1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("已启用 1").performClick()
        onNodeWithContentDescription("启用聊天助手守护").assertIsOn()
        onNodeWithText("聊天助手").performClick()
        onNodeWithText("已启用").assertExists()
        onNodeWithText("‹ 返回").performClick()
        onNode(hasSetTextAction()).performTextReplacement("EXAMPLE.CHAT")
        onNodeWithText("聊天助手").assertExists()
        onNodeWithContentDescription("启用聊天助手守护").performClick()
        waitUntil(10000) { onAllNodesWithText("还没有启用应用").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            val stopped = checkNotNull(g.dao.app(pkg))
            check(!stopped.enabled && stopped.enabledAt == null && stopped.bypass)
        }
        onNodeWithText("已安装").performClick()
        onNodeWithContentDescription("启用聊天助手守护").assertIsOff().performClick()
        waitUntil(10000) { onAllNodesWithText("已启用 1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("完成").performClick()
        onNodeWithText("已启用 1 个应用").assertExists()
        runBlocking {
            check(g.dao.app(pkg)?.enabledAt != null)
            check(g.dao.app(pkg)?.bypass == true)
            check(g.dao.app("example.other") == null)
        }
    }

    @Test fun appDefaultAndContactExceptionsAreEditable(): Unit = with(ui) {
        val g = activity.guard
        val pkg = "example.chat"
        runBlocking { g.dao.save(MonitoredApp(pkg, "聊天助手", true)) }
        waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
        repeat(5) { onNodeWithText("跳过").performClick() }
        onNodeWithText("选择要守护的应用").performScrollTo().performClick()
        onNodeWithText("已启用 1").performClick()
        waitUntil(10000) { onAllNodesWithText("聊天助手").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("聊天助手").performClick()
        onNodeWithText("未匹配联系人").performScrollTo().performClick()
        onNodeWithText("仅存档").performClick()
        waitUntil(10000) { runBlocking { g.dao.app(pkg)?.unmatched == Handling.ARCHIVE } }
        onNodeWithText("联系人独立设置").performScrollTo().performClick()
        onNodeWithText("新增").performClick()
        onAllNodes(hasSetTextAction())[0].performTextInput("小周")
        onNodeWithText("正常提醒").assertExists()
        onNodeWithText("提醒间隔").performScrollTo().performClick()
        onNodeWithText("1 分钟").performClick()
        fun save() {
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText("保存"))
            onNodeWithText("保存").performScrollTo().performClick()
        }
        save()
        waitUntil(10000) { onAllNodesWithText("小周").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("小周").performClick()
        onNodeWithText("1 分钟").assertExists()
        onNodeWithText("消息处理").performClick()
        onNodeWithText("完全忽略").performClick()
        save()
        waitUntil(10000) { runBlocking { g.dao.allContacts().singleOrNull()?.handling == Handling.IGNORE } }
        onNodeWithText("小周").performClick()
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("删除独立设置"))
        onNodeWithText("删除独立设置").performScrollTo().performClick()
        onNodeWithText("确定").performClick()
        waitUntil(10000) { onAllNodesWithText("还没有独立设置").fetchSemanticsNodes().isNotEmpty() }
        runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        onNodeWithText("未匹配联系人").assertExists()
        onNodeWithText("仅存档").assertExists()
    }

    @Test fun ruleScopeOnlyOffersEnabledAppsByName(): Unit = with(ui) {
        val g = activity.guard
        runBlocking {
            g.dao.save(MonitoredApp("example.chat", "聊天助手", true))
            g.dao.save(MonitoredApp("example.other", "其他应用"))
        }
        waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
        repeat(7) { onNodeWithText("跳过").performClick() }
        onNodeWithText("设置").performClick()
        onNodeWithText("关键词与忽略列表").performScrollTo().performClick()
        onNodeWithText("适用范围").performScrollTo().performClick()
        onNodeWithText("其他应用").assertDoesNotExist()
        onNodeWithText("example.other").assertDoesNotExist()
        onNodeWithText("聊天助手").performClick()
        onAllNodes(hasSetTextAction())[0].performTextInput("小周")
        onNodeWithText("添加规则").performScrollTo().performClick()
        waitUntil(10000) { runBlocking { g.dao.rules().first().singleOrNull()?.pkg == "example.chat" } }
    }

    @Test fun confirmReadAllHasEqualActionsAndCancelKeepsMessages(): Unit = with(ui) {
        val g = activity.guard
        runBlocking {
            g.dao.save(MonitoredApp("example.chat", "聊天助手", true))
            g.posted(Incoming("example.chat", "聊天助手", "message", System.currentTimeMillis(), "小周", "你好", person = "小周"))
        }
        waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
        repeat(7) { onNodeWithText("跳过").performClick() }
        onNodeWithText("全部已读").performClick()
        val left = onNodeWithText("取消").fetchSemanticsNode().boundsInRoot
        val right = onNodeWithText("确定").fetchSemanticsNode().boundsInRoot
        check(left.right < right.left && left.top == right.top && kotlin.math.abs(left.width - right.width) <= 1f)
        onNodeWithText("取消").performClick()
        onNodeWithText("全部已读").performClick()
        onNodeWithText("确定").performClick()
        waitUntil(10000) { onAllNodesWithText("暂无待确认消息").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun vendorPermissionIsRequestedOnlyInPicker(): Unit = with(ui) {
        val g = activity.guard
        val owner = "com.lbe.security.miui"
        shadowOf(g.packageManager).installPackage(PackageInfo().apply {
            packageName = owner
            applicationInfo = ApplicationInfo().apply { packageName = owner; nonLocalizedLabel = "权限管理" }
            permissions = arrayOf(PermissionInfo().apply { name = APP_LIST_PERMISSION; packageName = owner })
        })
        shadowOf(g).denyPermissions(APP_LIST_PERMISSION)
        waitUntil(10000) { onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty() }
        repeat(5) { onNodeWithText("跳过").performClick() }
        onNodeWithText("申请权限").assertDoesNotExist()
        onNodeWithText("选择要守护的应用").performScrollTo().performClick()
        waitUntil(10000) { onAllNodesWithText("申请权限").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("申请权限").assertHasClickAction()
        shadowOf(g).grantPermissions(APP_LIST_PERMISSION)
        activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitUntil(10000) { onAllNodesWithText("权限管理").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("已安装").assertExists()
    }
}
