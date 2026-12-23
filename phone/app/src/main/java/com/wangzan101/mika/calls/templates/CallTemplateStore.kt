package com.wangzan101.mika.calls.templates

import android.content.Context
import com.wangzan101.mika.core.calls.PhoneCallScene
import com.wangzan101.mika.core.calls.PhoneCallTemplate
import com.wangzan101.mika.backup.PlainData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64
import java.util.UUID

/**
 * 用户存的一个通话模板:常打的那类电话写一份任务,外拨页一键填进目标,Agent 拨号时也能点名套用。
 * [scene] 是 [PhoneCallScene.id](空 = 不分类);[number] 是可选的预存号码,[contact] 是从通讯录选号码时的联系人名。
 */
@Serializable
data class CallTemplate(
    val id: String,
    val name: String,
    val task: String,
    val scene: String = "",
    val number: String = "",
    val contact: String = "",
) {
    val sceneKind: PhoneCallScene? get() = PhoneCallScene.of(scene)

    fun toPort() = PhoneCallTemplate(name, task, sceneKind, number, contact)

    override fun toString() = "CallTemplate(id=$id, scene=$scene)"
}

internal interface CallTemplateBackend {
    fun read(): String?
    fun write(value: String): Boolean
}

/** 通话模板。没有内置模板:用户一个都没存时,外拨页和 Agent 提示词里都不出现模板。和通话交代一样存在本机(明文,随系统备份换机带走)。 */
class CallTemplateStore internal constructor(
    private val backend: CallTemplateBackend,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow<List<CallTemplate>>(emptyList())
    val items = mutable.asStateFlow()
    private val failed = MutableStateFlow(false)
    /** 存的模板读不出来:不覆盖,界面提示一句。 */
    val loadFailed = failed.asStateFlow()
    private var loaded = false

    @Synchronized fun load(): Boolean {
        if (loaded) return true
        return try {
            val raw = backend.read()
            require(raw == null || raw.length <= MAX_STORAGE_CHARS)
            val rows = raw?.let { json.decodeFromString<List<CallTemplate>>(it) }.orEmpty()
            require(rows.size <= MAX_TEMPLATES && rows.map { it.id }.distinct().size == rows.size)
            rows.forEach { require(valid(it)) }
            mutable.value = rows
            loaded = true
            failed.value = false
            true
        } catch (_: Exception) {
            failed.value = true
            false
        }
    }

    /** 新建或改一个模板;名称和任务去掉首尾空白,超限或为空时抛 [IllegalArgumentException],读不出旧数据时抛 [IllegalStateException]。 */
    @Synchronized fun save(draft: CallTemplate): CallTemplate {
        check(load()) { "Call templates could not be read; not overwriting them." }
        val row = draft.copy(
            id = draft.id.ifBlank(newId), name = draft.name.trim(), task = draft.task.trim(),
            scene = draft.sceneKind?.id.orEmpty(), number = draft.number.trim(),
            contact = draft.contact.trim().takeIf { draft.number.isNotBlank() }.orEmpty(),
        )
        require(valid(row)) { "Invalid call template." }
        val before = mutable.value
        val next = if (before.any { it.id == row.id }) before.map { if (it.id == row.id) row else it } else before + row
        require(next.size <= MAX_TEMPLATES) { "Too many call templates." }
        persist(next)
        return row
    }

    @Synchronized fun remove(id: String) {
        check(load()) { "Call templates could not be read; not overwriting them." }
        persist(mutable.value.filterNot { it.id == id })
    }

    /** 给 Agent 拨号工具的说明用;读不出时为空。 */
    fun forAgent(): List<PhoneCallTemplate> = if (load()) mutable.value.map(CallTemplate::toPort) else emptyList()

    private fun persist(next: List<CallTemplate>) {
        check(runCatching { backend.write(json.encodeToString(next)) }.getOrDefault(false)) { "Call templates could not be saved." }
        mutable.value = next
    }

    companion object {
        const val MAX_TEMPLATES = 30
        const val MAX_NAME_CHARS = 40
        /** 和拨号任务目标的上限一致:套用后整段填进目标。 */
        const val MAX_TASK_CHARS = 400
        private const val MAX_STORAGE_CHARS = 100_000

        private fun valid(row: CallTemplate): Boolean =
            Regex("[A-Za-z0-9_-]{1,100}").matches(row.id) &&
                row.name.isNotBlank() && row.name.length <= MAX_NAME_CHARS &&
                row.task.isNotBlank() && row.task.length <= MAX_TASK_CHARS &&
                row.number.length <= 40 && row.contact.length <= 100

        fun create(context: Context): CallTemplateStore {
            val prefs = context.applicationContext.getSharedPreferences("mika_call_templates", Context.MODE_PRIVATE)
            val cipher = PlainData.codec("mika-call-templates")
            return CallTemplateStore(object : CallTemplateBackend {
                override fun read(): String? {
                    val encoded = prefs.getString("encrypted_templates_v1", null) ?: return null
                    require(encoded.length <= 500_000)
                    val plain = cipher.decrypt(Base64.getDecoder().decode(encoded))
                    return try { plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
                }
                override fun write(value: String): Boolean {
                    val plain = value.toByteArray(Charsets.UTF_8)
                    return try {
                        prefs.edit().putString("encrypted_templates_v1", Base64.getEncoder().encodeToString(cipher.encrypt(plain))).commit()
                    } finally { plain.fill(0) }
                }
            })
        }
    }
}
