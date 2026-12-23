package com.wangzan101.mika.chat.ui

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import android.graphics.Bitmap
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.RecommendedTaskStore
import com.wangzan101.mika.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** 空输入框可直接填推荐任务;已有草稿时,误触只会询问,明确确认后才替换。 */
@RunWith(AndroidJUnit4::class)
class ChatRecommendationTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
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

    private fun show(runtime: Boolean = true) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ConversationStore(File(context.cacheDir, "chat-recommendation-test-" + UUID.randomUUID()))
        val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID()))
        recommendations.ensureLoaded { ChatCopy.recommendationSeeds() }
        val vm = ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            // 和应用里一样:设备支持附件时输入栏有「＋」,推荐任务在它的面板里
            sandboxReady = MutableStateFlow(runtime),
        )
        compose.setContent {
            ChatScreen(
                vm, Prerequisites.Check(emptyList()), MutableStateFlow<Bitmap?>(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = recommendations,
            )
        }
        compose.waitForIdle()
    }

    /** 推荐任务在输入栏「＋」面板的「常用任务」页里(空白页上轮换的是随机的 App 点子,不拿来测):进去点那一条。 */
    private fun pickFirstRecommendation(recommendation: ChatCopy.Example) {
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(recommendation.title).performScrollTo().performClick()
    }

    /** 不支持运行环境的手机也有「＋」:不能附图片和文件,写一句为什么;常用任务照样能用。 */
    @Test fun plusWithoutRuntimeKeepsEverythingButAttachments() {
        show(runtime = false)
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        listOf("plus-camera", "plus-album", "plus-files").forEach { compose.onNodeWithTag(it).assertDoesNotExist() }
        compose.onNodeWithTag("plus-clipboard").assertExists()
        compose.onNodeWithTag("plus-no-attach").assertExists()
        val recommendation = ChatCopy.examples.first()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(recommendation.title).performScrollTo().performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals(recommendation.prompt)
    }

    @Test fun emptyDraftIsPrefilledDirectly() {
        show()
        val recommendation = ChatCopy.examples.first()
        pickFirstRecommendation(recommendation)
        compose.onNodeWithTag("composer-field").assertTextEquals(recommendation.prompt)
        compose.onNodeWithText("替换当前草稿？").assertDoesNotExist()
    }

    @Test fun nonemptyDraftIsReplacedOnlyAfterConfirmation() {
        show()
        val original = "已经写好、还没发送的长草稿"
        val recommendation = ChatCopy.examples.first()
        compose.onNodeWithTag("composer-field").performTextInput(original)

        pickFirstRecommendation(recommendation)
        compose.onNodeWithText("替换当前草稿？").assertExists()
        compose.onNodeWithTag("composer-field").assertTextEquals(original)
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals(original)

        pickFirstRecommendation(recommendation)
        compose.onNodeWithTag("confirm-replace-draft").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals(recommendation.prompt)
    }
}
