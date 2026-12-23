package com.wangzan101.mika.voice.model

import java.net.URI
import java.time.LocalDate

/**
 * 服务商已宣布下线的语音模型,两类:
 * - [table]:旧 id → 官方替代 id,按请求的主机和能力分开。语音目录加载时把存着的旧 id 一次换掉
 *   ([VoiceCatalogStore.retireModels]);发请求前再按这张表换一遍(转写、实时通话),兜住还没进目录的旧配置。
 *   替代走另一个朗读接口的,[Retirement.ttsProtocol] 写新接口,迁移时朗读配置一起换过去。
 * - [shutdowns]:同一接口上没有替代、到期整条停掉的模型。到期前照常用;到期后目录里去掉这项能力,
 *   选着它的退回内置(朗读退回系统朗读),并记下名字给语音模型页提示一次;预设和聊天账号派生也不再提供。
 * 以后再有模型下线往这两张表里续加。
 */
object RetiredVoiceModels {
    data class Retirement(
        val host: String, val capability: VoiceCapability, val from: String, val to: String,
        /** 替代模型的朗读接口;null 表示和旧模型同一接口,只换 id。 */
        val ttsProtocol: TtsProtocol? = null,
    )

    /** [host] 上做 [capability] 的 [ids] 从 [date] 起停用,同一接口没有替代。 */
    data class Shutdown(val host: String, val capability: VoiceCapability, val ids: Set<String>, val date: LocalDate)

    const val OPENAI_HOST = "api.openai.com"

    /** 来源:https://developers.openai.com/api/docs/deprecations */
    val table: List<Retirement> = buildList {
        // 2027-02-26 下线;gpt-live-transcribe 是独立的实时转写会话,Mika 的整段上传走 gpt-transcribe
        listOf("gpt-4o-transcribe", "gpt-4o-mini-transcribe", "gpt-4o-mini-transcribe-2025-12-15", "whisper-1").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.STT, it, "gpt-transcribe"))
        }
        // 2027-01-20 下线
        listOf("gpt-realtime", "gpt-realtime-2025-08-28").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.REALTIME, it, "gpt-realtime-2.1"))
        }
        listOf("gpt-realtime-mini", "gpt-realtime-mini-2025-12-15", "gpt-realtime-mini-2025-10-06").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.REALTIME, it, "gpt-realtime-2.1-mini"))
        }
        // 2027-01-06 下线;官方替代 gpt-realtime-2.1-mini 不支持 /v1/audio/speech,朗读改走 Realtime
        listOf("gpt-4o-mini-tts", "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15", "tts-1", "tts-1-hd").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.TTS, it, "gpt-realtime-2.1-mini", TtsProtocol.OpenAiRealtimeSpeech))
        }
    }

    /** 现在没有到期停用、又没有替代的模型;以后有了往这里加。 */
    val shutdowns: List<Shutdown> = emptyList()

    /** [id] 在 [host] 上做 [capability] 到 [today] 是否已停用(无替代)。 */
    fun shutDown(
        host: String?, capability: VoiceCapability, id: String, today: LocalDate = LocalDate.now(), list: List<Shutdown> = shutdowns,
    ): Boolean {
        if (host == null) return false
        return list.any {
            it.capability == capability && id in it.ids && it.host.equals(host, ignoreCase = true) && !today.isBefore(it.date)
        }
    }

    /** [id] 在 [host] 上做 [capability] 已下线时的那条替代;不在表里返回 null。 */
    fun retirement(host: String?, capability: VoiceCapability, id: String): Retirement? {
        if (host == null) return null
        return table.firstOrNull { it.capability == capability && it.from == id && it.host.equals(host, ignoreCase = true) }
    }

    /** [id] 在 [host] 上做 [capability] 已下线时的替代 id;不在表里返回 null。 */
    fun replacement(host: String?, capability: VoiceCapability, id: String): String? = retirement(host, capability, id)?.to

    /** 表里有没有这个 id(不看主机);用来省掉不相干模型的主机查询。 */
    fun listed(capability: VoiceCapability, id: String, list: List<Shutdown> = shutdowns): Boolean =
        table.any { it.capability == capability && it.from == id } || list.any { it.capability == capability && id in it.ids }

    /** 下线了换成替代 id,否则原样。 */
    fun current(host: String?, capability: VoiceCapability, id: String): String = replacement(host, capability, id) ?: id

    /** 接口地址(https / wss 都行)的主机;解析不了返回 null。 */
    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()
}
