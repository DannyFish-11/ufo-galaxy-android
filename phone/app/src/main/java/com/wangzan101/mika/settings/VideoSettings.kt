package com.wangzan101.mika.settings

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 用户选的视频服务和模型;[providerId] 是已添加的服务商 id,或在视频页添加的 [VideoService.id]。
 * [backendId] 是 [com.wangzan101.mika.core.model.VideoBackend.id]:服务商地址后来改了、不再说这种协议时,
 * [VideoProviders.resolve] 认出来,不把请求发错地方。
 */
data class VideoChoice(val providerId: String, val model: String, val backendId: String)

/**
 * 只为视频添加的服务:只做视频的服务、中转站。地址不必是官方的,协议由用户在表单里选([backendId])。
 * 不进对话服务商列表,Key 加密后单独存。
 */
data class VideoService(val id: String, val name: String, val baseUrl: String, val backendId: String) {
    companion object {
        const val ID_PREFIX = "video-service-"
    }
}

/**
 * 视频生成设置:选了服务、填了模型就提供 video_generate;[choice] 为 null 是「不使用」。
 * 时长、比例、清晰度由 Mika 每次按用户的话传给工具,没说时用这里的兜底值(模型不支持时工具退到它支持的值);
 * 每个任务最多 [MAX_PER_TASK] 个。这些都不再是设置。
 */
data class VideoSettingsState(
    val choice: VideoChoice? = null,
    val services: List<VideoService> = emptyList(),
) {
    /** 选了服务、填了模型。 */
    val active: Boolean get() = choice != null && choice.model.isNotBlank()

    companion object {
        const val MAX_PER_TASK = 1
        const val DEFAULT_DURATION_SEC = 5
        const val DEFAULT_ASPECT = "16:9"
        const val DEFAULT_RESOLUTION = "720p"
    }
}

class VideoSettings(private val prefs: SharedPreferences, cipher: KeyCipher? = null) {
    private val keys = MediaServiceKeys(prefs, KEYS_KEY, cipher)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<VideoSettingsState> = _state.asStateFlow()

    fun setChoice(choice: VideoChoice?) = update { copy(choice = choice) }

    fun service(id: String): VideoService? = _state.value.services.firstOrNull { it.id == id }

    /** 新加一个视频服务并选中它;[model] 沿用页面上已经填的模型名。 */
    fun addService(name: String, baseUrl: String, key: String?, backendId: String, model: String): VideoService {
        val service = VideoService(VideoService.ID_PREFIX + UUID.randomUUID(), name, baseUrl, backendId)
        keys.set(service.id, key)
        update { copy(services = services + service, choice = VideoChoice(service.id, model, backendId)) }
        return service
    }

    fun removeService(id: String) {
        keys.set(id, null)
        update { copy(services = services.filterNot { it.id == id }, choice = choice?.takeIf { it.providerId != id }) }
    }

    fun serviceKey(id: String): String? = keys.get(id)

    private fun update(block: VideoSettingsState.() -> VideoSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): VideoSettingsState {
        val raw = prefs.getString(KEY, null) ?: return VideoSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: VideoSettingsState()
    }

    private fun encode(state: VideoSettingsState): JsonObject = buildJsonObject {
        state.choice?.let { c ->
            put("providerId", c.providerId)
            put("model", c.model)
            put("protocol", c.backendId)
        }
        put("services", buildJsonArray {
            state.services.forEach { s ->
                add(buildJsonObject {
                    put("id", s.id)
                    put("name", s.name)
                    put("baseUrl", s.baseUrl)
                    put("protocol", s.backendId)
                })
            }
        })
    }

    private fun decode(obj: JsonObject): VideoSettingsState {
        fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
        val providerId = str(obj, "providerId")
        // 认不认得这种协议、服务商还对不对得上,交给 [VideoProviders.resolve];这里原样读回来
        val backendId = str(obj, "protocol")
        val choice = if (providerId.isNullOrBlank() || backendId.isNullOrBlank()) null
        else VideoChoice(providerId, str(obj, "model").orEmpty(), backendId)
        val services = (obj["services"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o, "id") ?: return@mapNotNull null
            val url = str(o, "baseUrl") ?: return@mapNotNull null
            val backend = str(o, "protocol") ?: return@mapNotNull null
            VideoService(id, str(o, "name").orEmpty(), url, backend)
        }
        return VideoSettingsState(choice = choice, services = services)
    }

    companion object {
        private const val KEY = "video_settings"
        /** 「服务 id → Key 密文」的 JSON，备份按 [com.wangzan101.mika.backup.BackupPrefs] 的登记逐项解密、重加密。 */
        internal const val KEYS_KEY = "video_service_keys"

        fun get(context: Context) = VideoSettings(
            context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
            KeystoreKeyCipher(),
        )
    }
}
