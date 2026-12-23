package com.wangzan101.mika.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.RecommendedTaskStore
import com.wangzan101.mika.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import com.wangzan101.mika.chat.ui.ChatScreen
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.TaskActions
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.settings.ui.models.use
import com.wangzan101.mika.chat.ui.AttachCopy
import com.wangzan101.mika.task.ui.RecommendedTasksScreen

@RunWith(AndroidJUnit4::class)
class SavedTasksDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "saved-tasks-test-${UUID.randomUUID()}").apply { mkdirs() }
    private val taskFile = File(directory, "tasks.json")
    private val tasks = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
    private val conversations = ConversationStore(File(directory, "chats"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val started = mutableListOf<String>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { started += goal }
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    @After fun cleanUp() { scope.cancel(); directory.deleteRecursively() }

    /** 同一用例里聊天屏与常用任务页来回切:Compose 测试规则只允许 setContent 一次,所以只挂一个宿主、换页靠状态。 */
    private var page by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var hosted = false

    private fun host(content: @Composable () -> Unit) {
        compose.runOnUiThread { page = content }
        if (!hosted) {
            hosted = true
            compose.setContent { page?.invoke() }
        }
        compose.waitForIdle()
    }

    /** 对话里用常用任务:输入栏「＋」→「常用任务」→ 点那一条(空对话页轮换的是 App 点子,不是常用任务)。 */
    private fun pickInChat(title: String) {
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(title).performScrollTo().performClick()
    }

    private fun show(): ChatViewModel {
        val vm = ChatViewModel(scope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None),
            // 和应用里一样:设备支持附件时输入栏有「＋」,常用任务在它的面板里
            actions, conversations, sandboxReady = MutableStateFlow(true),
            io = Dispatchers.Main.immediate)
        compose.runOnUiThread { vm.openConversation("history") }
        host {
            ChatScreen(vm, Prerequisites.Check(emptyList()), MutableStateFlow<Bitmap?>(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = tasks)
        }
        return vm
    }

    /** 常用任务页点一条交给它开新对话的提示词;管理类用例直接组合这个屏。 */
    private val used = mutableListOf<String>()
    private fun showSavedTasks() = host { RecommendedTasksScreen(tasks, onBack = {}, onUse = { used += it }) }

    @Test fun saveHistoryEditAndReuseWithoutSendingOrLosingDraft() {
        val prompt = "打开浏览器，搜索日语五十音学习资料，整理三个适合初学者的练习方法。"
        val original = Turn("> [Quoting your earlier reply]\n> 先学五十音，再练习单词。\n\n$prompt", "已整理好学习资料。", "succeeded")
        conversations.append("history", original)
        val historyBefore = conversations.turns("history")
        show()
        compose.onNodeWithText("已整理好学习资料。").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-save-task").assertDoesNotExist()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-menu").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText(prompt).performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-save-task").performClick()
        compose.onNodeWithTag("saved-task-prompt").assert(hasText(prompt))
        compose.onNodeWithTag("saved-task-title").performTextReplacement("日语入门资料")
        snapshot("save")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        assertEquals(historyBefore, conversations.turns("history"))

        showSavedTasks()
        snapshot("list")
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithText("日语入门资料").performClick()
        val edited = "$prompt\n附上来源链接。"
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement(edited)
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.single().prompt == edited }
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertTrue(started.isEmpty())
    }

    /** 平时点一条就交出它的提示词(开新对话用),带空要填的先填好再交;不发送,也不改动这条任务。 */
    @Test fun tappingTaskHandsPromptToNewChat() {
        tasks.add("整理下载文件", "查看下载目录，按文件类型整理一份清单。")
        tasks.add("比价", "在淘宝和京东比一下{{商品}}的价格", fillIn = true)
        showSavedTasks()
        compose.onNodeWithText("整理下载文件").performClick()
        assertEquals(listOf("查看下载目录，按文件类型整理一份清单。"), used)
        compose.onNodeWithText("比价").performClick()
        compose.onNodeWithTag("task-fill-0").performTextReplacement("耳机")
        compose.onNodeWithTag("task-fill-apply").performClick()
        assertEquals("在淘宝和京东比一下耳机的价格", used.last())
        assertTrue(started.isEmpty())
    }

    /** 设置里平时只有名字和箭头;点「编辑」才出现减号,点减号确认后删掉。 */
    @Test fun settingsListDeletesOnlyInEditMode() {
        tasks.add("整理下载文件", "查看下载目录，按文件类型整理一份清单。")
        host { RecommendedTasksScreen(tasks, onBack = {}) }
        compose.onNodeWithText("整理下载文件").assertExists()
        compose.onNodeWithTag("recommendations-minus").assertDoesNotExist()
        compose.onNodeWithContentDescription("删除").assertDoesNotExist()
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithTag("recommendations-minus").performClick()
        compose.onNodeWithTag("recommendations-delete").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.isEmpty() }
        compose.onNodeWithTag("recommendations-edit-mode").assertDoesNotExist()
        assertTrue(started.isEmpty())
    }

    @Test fun manuallyCreateValidateCancelAndDelete() {
        showSavedTasks()
        compose.onNodeWithText("添加常用任务").performClick()
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("请填写标题").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("请填写标题").assertExists()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("整理下载文件")
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement("查看下载目录，按文件类型整理一份清单。")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithText("整理下载文件").performClick()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("取消的修改")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("整理下载文件").assertExists()
        compose.onNodeWithTag("recommendations-minus").performClick()
        compose.onNodeWithTag("recommendations-delete").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.isEmpty() }
        compose.onNodeWithText("还没有常用任务").assertExists()
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { listOf("不要恢复" to "默认内容") } }
        assertTrue(reopened.tasks.value.isEmpty())
        assertTrue(started.isEmpty())
    }


    @OptIn(ExperimentalTestApi::class)
    @Test fun insertFieldsAndReuseForPurchasingLearningAndRepairs() {
        showSavedTasks()
        compose.onNodeWithText("添加常用任务").performClick()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("整理沟通需求")
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement("查看测试联系人")
        compose.onNodeWithTag("saved-task-prompt").performTextInputSelection(androidx.compose.ui.text.TextRange(2, 7))
        for ((name, suffix) in listOf("联系人" to "在", "时间范围" to "的消息，整理", "关注内容" to "。")) {
            compose.onNodeWithTag("task-field-add").performScrollTo().performClick()
            compose.onNodeWithTag("task-field-insert").assertIsNotEnabled()
            compose.onNodeWithTag("task-field-name").performTextReplacement(name)
            compose.onNodeWithTag("task-field-insert").performClick()
            compose.onNodeWithTag("saved-task-prompt").performTextInput(suffix)
        }
        val template = "查看{{联系人}}在{{时间范围}}的消息，整理{{关注内容}}。"
        // 编辑框里填空只显示名字,不露花括号;存下来的仍是带花括号的模板(下面核对)
        compose.onNodeWithTag("saved-task-prompt").assert(hasText("查看联系人在时间范围的消息，整理关注内容。"))
        snapshot("template-editor")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        assertTrue(tasks.tasks.value.single().fillIn)
        show()
        pickInChat("整理沟通需求")
        compose.onNodeWithTag("task-fill-apply").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("")

        var previous = ""
        val scenarios = listOf(
            listOf("测试采购", "近三天", "尺寸、数量和交期"),
            listOf("日语学习群", "今天", "五十音记忆方法"),
            listOf("维修师傅", "本周", "故障现象、地址和上门时间"),
        )
        for ((index, values) in scenarios.withIndex()) {
            pickInChat("整理沟通需求")
            compose.onNodeWithTag("task-fill-0").assert(hasText(""))
            compose.onNodeWithTag("task-fill-apply").assertIsNotEnabled()
            values.forEachIndexed { i, value -> compose.onNodeWithTag("task-fill-$i").performTextReplacement(value) }
            if (index == 0) snapshot("template-form")
            compose.onNodeWithTag("task-fill-apply").performClick()
            if (previous.isNotEmpty()) {
                compose.onNodeWithTag("composer-field").assertTextEquals(previous)
                compose.onNodeWithTag("confirm-replace-draft").performClick()
            }
            previous = "查看${values[0]}在${values[1]}的消息，整理${values[2]}。"
            compose.onNodeWithTag("composer-field").assertTextEquals(previous)
            if (index == 0) snapshot("template-filled")
        }
        assertEquals(template, tasks.tasks.value.single().prompt)
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertFalse(taskFile.readText().contains("测试采购"))
        assertTrue(started.isEmpty())
    }

    @Test fun homeTemplatesProtectDraftAndLegacyBracesStayLiteral() {
        tasks.add("普通文字", "原样保留{{内容}}")
        tasks.add("学习方法", "搜索{{主题}}，整理{{主题}}的练习方法。", fillIn = true)
        show()
        pickInChat("普通文字")
        compose.onNodeWithTag("composer-field").assertTextEquals("原样保留{{内容}}")
        compose.onNodeWithTag("task-fill-apply").assertDoesNotExist()
        pickInChat("学习方法")
        compose.onNodeWithTag("task-fill-1").assertDoesNotExist()
        compose.onNodeWithTag("task-fill-0").performTextReplacement("日语五十音")
        compose.onNodeWithTag("task-fill-apply").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("原样保留{{内容}}")
        pickInChat("学习方法")
        compose.onNodeWithTag("task-fill-0").performTextReplacement("日语五十音")
        compose.onNodeWithTag("task-fill-apply").performClick()
        compose.onNodeWithTag("confirm-replace-draft").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("搜索日语五十音，整理日语五十音的练习方法。")
        assertTrue(started.isEmpty())
    }

    private fun snapshot(name: String) {
        compose.waitForIdle()
        // Window-manager dialog animations are outside Compose idling. Capture the settled window.
        android.os.SystemClock.sleep(800)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), "saved-task-$name-${bitmap.width}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
