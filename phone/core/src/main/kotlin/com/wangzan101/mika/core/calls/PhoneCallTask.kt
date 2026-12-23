package com.wangzan101.mika.core.calls

import com.wangzan101.mika.core.tool.ArgError
import java.util.Collections
import kotlinx.serialization.json.*

/** Owner instructions for one outgoing call. They do not change the phone's saved profile. */
data class PhoneCallTask(
    val goal: String,
    val questions: List<String> = emptyList(),
    val context: String = "",
    val constraints: String = "",
    /** 这通电话属于哪类事(用户的通话模板带来的);null = 没说,电话照通用办法打。 */
    val scene: PhoneCallScene? = null,
) {
    override fun toString() = "PhoneCallTask(questions=${questions.size})"
}

/**
 * 一通外拨电话属于哪类事。只用来给通话提示词加一行「这类电话对方常问什么」,让 Mika 提前想好怎么答,
 * 不改变授权边界。[id] 是工具参数和存储里的写法,不改名;新类别加新的一项。
 */
enum class PhoneCallScene(val id: String) {
    Restaurant("restaurant"),
    Salon("salon"),
    Hotel("hotel"),
    Delivery("delivery"),
    Clinic("clinic"),
    Cancellation("cancellation"),
    Repair("repair"),
    CarService("car_service");

    companion object {
        fun of(id: String?): PhoneCallScene? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 用户在电话设置里存的一个通话模板,列给模型套用。[number] 是用户给模板预存的号码(空 = 没存),
 * [contact] 是从通讯录选号码时的联系人名,只用来让模型认出「打给张三」指的是哪个模板。
 */
data class PhoneCallTemplate(
    val name: String,
    val task: String,
    val scene: PhoneCallScene? = null,
    val number: String = "",
    val contact: String = "",
) {
    override fun toString() = "PhoneCallTemplate(scene=${scene?.id})"
}

// These limits match the Android CallTaskBrief used by the native call runtime.
private const val GOAL_LIMIT = 400
private const val QUESTION_COUNT_LIMIT = 8
private const val QUESTION_LIMIT = 200
private const val CONTEXT_LIMIT = 1_000
private const val CONSTRAINT_LIMIT = 600

internal const val CALL_TASK_FIELD = "task"
private const val SCENE_FIELD = "scene"
private val fields = setOf("goal", "questions", "context", "constraints", SCENE_FIELD)

internal val phoneCallTaskSchema = buildJsonObject {
    put("type", "object")
    put("description", "The user's instructions for this call only. Include task whenever the user provided an objective. Do not invent instructions.")
    putJsonObject("properties") {
        put("goal", textSchema("The user's goal for this call.", GOAL_LIMIT, min = 1))
        putJsonObject("questions") {
            put("type", "array")
            put("description", "Specific questions the user asked the assistant to ask, in order.")
            put("maxItems", QUESTION_COUNT_LIMIT)
            put("items", textSchema("One question to ask.", QUESTION_LIMIT, min = 1))
        }
        put("context", textSchema("Relevant background the user supplied for this call.", CONTEXT_LIMIT))
        put("constraints", textSchema("Limits the user gave, including what must not be promised or shared.", CONSTRAINT_LIMIT))
        putJsonObject(SCENE_FIELD) {
            put("type", "string")
            put("description", "Only when the call uses one of the user's saved call templates that has a scene: that scene, exactly as listed. Omit otherwise.")
            putJsonArray("enum") { PhoneCallScene.entries.forEach { add(it.id) } }
        }
    }
    putJsonArray("required") { add("goal") }
    put("additionalProperties", false)
}

private fun textSchema(description: String, max: Int, min: Int = 0) = buildJsonObject {
    put("type", "string")
    put("description", description)
    if (min > 0) put("minLength", min)
    put("maxLength", max)
}

/** A missing task keeps old clients working; an invalid supplied task must never become a plain dial. */
internal fun parsePhoneCallTask(value: JsonElement?): PhoneCallTask? {
    if (value == null) return null
    val task = value as? JsonObject ?: throw ArgError(CALL_TASK_FIELD, "must be an object")
    if (task.keys.any { it !in fields }) throw ArgError(CALL_TASK_FIELD, "only goal, questions, context, constraints and scene are allowed")
    val goal = parseText(task["goal"], "task.goal", GOAL_LIMIT, min = 1)
    val questions = task["questions"]?.let { supplied ->
        val items = supplied as? JsonArray ?: throw ArgError("task.questions", "must be an array of strings")
        if (items.size > QUESTION_COUNT_LIMIT) throw ArgError("task.questions", "must contain at most $QUESTION_COUNT_LIMIT items")
        Collections.unmodifiableList(items.map { parseText(it, "task.questions", QUESTION_LIMIT, min = 1) })
    }.orEmpty()
    return PhoneCallTask(
        goal, questions,
        parseText(task["context"], "task.context", CONTEXT_LIMIT),
        parseText(task["constraints"], "task.constraints", CONSTRAINT_LIMIT),
        task[SCENE_FIELD]?.let { supplied ->
            val id = parseText(supplied, "task.scene", max = 32, min = 1)
            PhoneCallScene.of(id) ?: throw ArgError("task.scene", "must be one of ${PhoneCallScene.entries.joinToString { it.id }}")
        },
    )
}

private fun parseText(value: JsonElement?, field: String, max: Int, min: Int = 0): String {
    if (value == null && min == 0) return ""
    val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        ?: throw ArgError(field, "must be a string")
    if (text.length < min) throw ArgError(field, "must not be blank")
    if (text.length > max) throw ArgError(field, "must be at most $max characters")
    return text
}
