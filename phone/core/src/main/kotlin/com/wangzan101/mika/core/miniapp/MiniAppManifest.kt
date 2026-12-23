package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** 读写 app.json 用的 Json：不认识的键直接报错（清单写错字要早发现），默认值不写出去。 */
val MiniAppJson = Json { ignoreUnknownKeys = false; encodeDefaults = false }

/** uses 里能声明的额外能力：ai 调轻量模型、net 页面联网、task 派 Mika 去办、script 脚本动作。 */
val KNOWN_USES = setOf("ai", "net", "task", "script")

/** 小应用的清单 app.json（设计稿 §6.2）。是否合法由 [ManifestCheck] 判断，解析只管形状。 */
@Serializable
data class MiniAppManifest(
    val schema: Int = 1,
    val name: String,
    val description: String = "",
    /** 给 Mika 看的「什么时候用、怎么用」，进开局索引。 */
    val forMika: String = "",
    val tables: Map<String, TableDecl> = emptyMap(),
    val actions: Map<String, ActionDecl> = emptyMap(),
    val feeds: List<FeedDecl> = emptyList(),
    val uses: Set<String> = emptySet(),
    /** 界面入口，相对版本目录。 */
    val ui: String = "ui/index.html",
    /** 引用的组件库版本。 */
    val lib: Int = 1,
)

@Serializable
data class TableDecl(val columns: Map<String, ColumnDecl>)

@Serializable
data class ColumnDecl(
    val type: ColType,
    val required: Boolean = false,
    /** 缺省值；time 列可写 "now"、"today"，date 列可写 "today"（随写入时刻变，见 [Values.defaultDependsOnNow]）。 */
    val default: JsonElement? = null,
    /** enum 列可选的值。 */
    val values: List<String> = emptyList(),
    /** ref 列指向的本应用的表。 */
    val ref: String? = null,
)

/** 列类型（设计稿 §6.3）：money 存整数分、time 存毫秒、date 存 yyyy-MM-dd、file 存 data/files/ 下的相对路径。 */
@Serializable
enum class ColType { text, number, money, bool, time, date, `enum`, ref, json, file }

/** 动作种类（设计稿 §7.1）；前三种是写动作。 */
@Serializable
enum class ActionKind { insert, update, delete, query, aggregate, ask_mika, ai, script }

@Serializable
data class ActionDecl(
    val title: String,
    val kind: ActionKind,
    val table: String? = null,
    /** 收哪些列当参数；不写时 insert 收表的全部列。 */
    val params: List<String>? = null,
    /** 参数名 → "<列> <比较符>"，如 "from": "at >="。 */
    val filters: Map<String, String> = emptyMap(),
    /** "<列>" 或 "<列> asc|desc"。 */
    val orderBy: String? = null,
    val limit: Int? = null,
    val groupBy: List<String> = emptyList(),
    val count: Boolean = false,
    val sum: List<String> = emptyList(),
    val avg: List<String> = emptyList(),
    val min: List<String> = emptyList(),
    val max: List<String> = emptyList(),
    /** ask_mika 派给 Mika 的目标模板。 */
    val goal: String? = null,
    /** ai 动作的提示词模板。 */
    val prompt: String? = null,
    /** ai 动作的输出交给哪个写动作。 */
    val then: String? = null,
    /** script 动作的脚本，相对版本目录。 */
    val file: String? = null,
    /** script 动作运行前跑的只读查询：名字 → SQL。 */
    val inputs: Map<String, String> = emptyMap(),
    /** script 动作允许经哪些写动作写入。 */
    val writes: List<String> = emptyList(),
)

/** 数据来源（设计稿 §9）：什么时候（on）+ 怎么取（goal 或通知正则）+ 经哪个写动作写（then）。 */
@Serializable
data class FeedDecl(
    val id: String,
    val title: String,
    val on: FeedOn,
    val then: String,
    /** 定时、网页条件这两种由无人在场的 Run 去办的目标。 */
    val goal: String? = null,
    /** 固定填进写动作的参数。 */
    val fill: Map<String, JsonElement> = emptyMap(),
    /** 通知正则没取全参数时用轻量模型再抽一次。 */
    val ai: Boolean = false,
)

/** 三种触发恰好写一种。 */
@Serializable
data class FeedOn(val schedule: ScheduleOn? = null, val webCheck: WebCheckOn? = null, val notification: NotificationOn? = null)

/** weekdays 1..7 对应周一到周日。 */
@Serializable
data class ScheduleOn(val everyMinutes: Int? = null, val dailyAt: List<String> = emptyList(), val weekdays: List<Int> = emptyList())

@Serializable
data class WebCheckOn(val condition: String, val everyMinutes: Int)

/** apps 是绑定项（导出时清空）；match 的命名组直接成为写动作的参数。 */
@Serializable
data class NotificationOn(val apps: List<String> = emptyList(), val match: String)

/** ask_mika 的 goal、ai 的 prompt 里的 `{{参数名}}`（花括号里两侧可以有空格）。 */
private val PLACEHOLDER = Regex("\\{\\{\\s*([^{}\\s]+)\\s*\\}\\}")

/** 模板里引用到的参数名，按出现先后、去重。 */
fun templateParams(template: String): List<String> = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.distinct().toList()

/**
 * 按 [values] 填模板：每个 `{{参数名}}` 一次换成值（值里再出现的 `{{…}}` 不会再被换）；
 * [values] 里没有的参数名原样留着，调用方先用 [templateParams] 查齐。
 */
fun fillTemplate(template: String, values: Map<String, String>): String =
    PLACEHOLDER.replace(template) { m -> values[m.groupValues[1]] ?: m.value }

/** 解析 app.json；只查 JSON 形状，内容是否合法另用 [ManifestCheck.issues]。 */
fun parseManifest(text: String): Result<MiniAppManifest> = runCatching { MiniAppJson.decodeFromString(MiniAppManifest.serializer(), text) }
