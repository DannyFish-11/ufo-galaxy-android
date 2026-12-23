package com.wangzan101.mika.calls.persona

import android.content.Context
import android.util.Log
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.calls.CallScenes
import com.wangzan101.mika.calls.CallTaskBrief
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.decision.DecisionPolicy
import com.wangzan101.mika.frontdesk.deskModel
import com.wangzan101.mika.frontdesk.phoneEffortCap
import com.wangzan101.mika.settings.DecisionSettings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 把人设电话的预备台词接到这台手机的模型上。 */
internal object PersonaCalls {
    /**
     * 外拨带任务的标准通话用的计划器:写台词用电话的思考模型(档位同电话),选句用决策服务。
     * 决策服务没配或思考模型建不出来时为 null,电话照常现想。
     */
    fun planner(context: Context, cfg: CallPersonaConfig, brief: CallTaskBrief): CallPlanner? {
        val app = context.applicationContext
        val decision = runCatching { DecisionSettings.get(app).createModel() }.getOrNull() ?: return null
        val model = runCatching { deskModel(app, effortCap = phoneEffortCap) }.getOrNull() ?: return null
        return CallPlanner(
            cfg = cfg,
            task = PersonaPrompt.task(brief),
            commonAsks = brief.sceneKind?.let(CallScenes::commonAsksZh),
            chat = { system, user ->
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(user)), Author.User)), emptyList())
                    .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            },
            decide = { state, intro, options ->
                val choice = decision.choose(buildJsonObject { state.forEach { (k, v) -> put(k, v) } }, intro, options, null)
                choice.choice to choice.probability
            },
            threshold = DecisionPolicy.MIN_PROBABILITY,
            log = { if (BuildConfig.DEBUG) Log.d("MikaPersona", it) },
        )
    }
}
