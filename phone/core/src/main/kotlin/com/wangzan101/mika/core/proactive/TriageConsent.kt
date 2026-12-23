package com.wangzan101.mika.core.proactive

import com.wangzan101.mika.core.model.ChatModel

/** 判定实际会用的服务商和模型(轻量模型,没有用主模型);[providerName] 只给界面说是哪一家。 */
data class TriageTarget(val providerId: String, val providerName: String, val model: String)

/**
 * 后台的模型请求是哪一种。回复有多长差得很远:判定、归纳话题回的是几条短的标记;分段、当日、周、月归纳回的是
 * 十几句、每句上百字的话([long])。建模型时据此定回复上限,不能一个上限管所有的。
 */
enum class ProactiveCall(val long: Boolean) {
    Triage(false), Learn(false), Notes(true), Day(true), Span(true),
}

/** 建好的模型和它用的服务商、模型:两样出自同一次读配置,发请求前就对着这个 [target] 查同意。 */
class TargetedModel(val target: TriageTarget, val model: ChatModel)

/**
 * 这一次发给哪一家的哪个模型:读取通知开着时就是模型页里选好的那个(不另外问)。请求发出时记下,回来时对一下,
 * 中途换了模型或关了开关,这次的结果不用。
 */
data class TriageConsent(val providerId: String, val model: String) {
    /** 有模型可用就算数;没有模型时不算。 */
    fun covers(target: TriageTarget?): Boolean = target != null

    /** 记下的是不是正好这一家的这个模型(连不上时记下是谁连不上,换了就马上再试)。 */
    fun isFor(target: TriageTarget?): Boolean = target != null && target.providerId == providerId && target.model == model

    companion object {
        fun of(target: TriageTarget) = TriageConsent(target.providerId, target.model)
    }
}

/** 后台的模型请求(判定和归纳)现在能不能发。 */
enum class TriageGate {
    Off,
    /** 开着,但没配模型。 */
    NoModel,
    /** 开着,但还没同意过(没配模型时打开的,配好之后在页面上确认)。 */
    NeedsConsent,
    Ready;

    companion object {
        fun of(on: Boolean, consent: TriageConsent?, target: TriageTarget?): TriageGate = when {
            !on -> Off
            target == null -> NoModel
            consent?.covers(target) != true -> NeedsConsent
            else -> Ready
        }
    }
}
