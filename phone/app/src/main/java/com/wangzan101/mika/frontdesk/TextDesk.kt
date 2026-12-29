package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationTitler
import com.wangzan101.mika.core.assembly.DeskToolIndex
import com.wangzan101.mika.core.frontdesk.AloneJudge
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ModelFacts
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.crossdevice.CenterBrain
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ModelChoice
import kotlinx.coroutines.withContext

/**
 * 按此刻设置里的模型新造一个对话 [conversationId] 的文字前台(聊天页和外部入口用同一个);没配模型时为 null。
 * 每一轮(回话、汇报)都新造一个,所以设置里换了模型,下一句就用新的。
 * 跨设备连着时由电脑上的智能体在两边共用的那段对话里回答([CenterBrain]),手机单独就能做完的事由手机当场去做;
 * 没连着、中途断了由手机自己答。
 * [via] 是用户此刻经哪个别的 AI 在说(外部入口);在 Mika 里说时为 null。
 */
fun textDeskBrain(app: MikaApp, conversationId: String, mainOverride: ModelChoice?, via: String? = null): DeskBrain? {
    val session = ModelSession.of(conversationId)
    val model = deskModel(app, session, mainOverride, app.conversations.runReasoningEffort(conversationId))
    // 几处一个词的判断用轻量模型,没配时用前台自己的
    val judge = app.tasks.modelSnapshot(app, session, mainOverride).oneShotLight ?: model
    val local = model?.let { localDeskBrain(app, conversationId, it, checkNotNull(judge), via) }
    if (!app.crossDevice.ready()) return local
    val alone = judge?.let { AloneJudge(it) { problem -> MikaLog.w("MikaDesk", problem) } }
    return CenterBrain(app.crossDevice, conversationId, local, alone, app.deskTurns.line(conversationId)::onItsOwn,
        onPhone = { tr(R.string.cross_device_on_phone) }, undelivered = { tr(R.string.cross_device_files_failed) }) { tr(R.string.cross_device_offline) }
}

/** 前台要的提示词、工具说明和模型资料先在后台读好:它们只在第一次用到时读,不然开 App 后的第一句会卡着界面读。 */
fun warmTextDesk() {
    DeskPrompt.user(spoken = false, toolIndex = DeskToolIndex.text)
    DeskTools.specs(DeskToolSet.User)
    ModelFacts.outputTokens("", "")
}

private fun localDeskBrain(app: MikaApp, conversationId: String, model: ChatModel, judge: ChatModel, via: String?): DeskBrain = LlmBrain(
    model,
    DeskPrompt.user(spoken = false, persona = deskPersona(app), toolIndex = DeskToolIndex.text, via = via),
    DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
    background = app.desks.background(conversationId),
    log = { MikaLog.w("MikaDesk", it) },
    judge = judge,
)

/** 前台接的新对话不经任务那边起标题,按第一句话起一次;轻量模型在前,主模型兜底,用量记在这条对话上。 */
suspend fun titleDeskConversation(app: MikaApp, conversationId: String, first: String) {
    val conversations = app.conversations
    withContext(conversations.meter(conversationId)) {
        ConversationTitler.ensure(conversations, conversationId, first, {
            val models = app.tasks.modelSnapshot(session = ModelSession.of(conversationId), context = app,
                mainOverride = conversations.settings(conversationId).main)
            listOfNotNull(models.oneShotLight, models.oneShotMain)
        }, language = AppLanguage.resolved(app).tag)
    }
}
