package top.yexkr.noticeguard

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PermissionInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import top.yexkr.noticeguard.data.Settings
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
        onNodeWithText("聊天助手").performScrollTo().assertIsOff().performClick()
        waitUntil(10000) { onAllNodesWithText("已选 1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("已选 1").performClick()
        onNodeWithText("聊天助手").assertIsOn()
        onNodeWithText("独立设置").assertHasClickAction()
        onNode(hasSetTextAction()).performTextReplacement("EXAMPLE.CHAT")
        onNodeWithText("聊天助手").assertExists()
        onNodeWithText("完成").performClick()
        onNodeWithText("已选 1 个应用").assertExists()
        runBlocking {
            check(g.dao.app(pkg)?.enabledAt != null)
            check(g.dao.app("example.other") == null)
        }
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
