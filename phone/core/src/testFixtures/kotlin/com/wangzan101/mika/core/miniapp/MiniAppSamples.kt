package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 测试用的三个样板小应用（设计稿 §17）。唯一的来源是内置技能 miniapp-authoring 的例子
 * （`skills/miniapp-authoring/examples/` 下的三份 JSON，每份是一次新建用的 miniapp_save 参数）：账本照抄 §6.2 的清单，
 * 另两份照同样写法；这里只把清单和界面入口文件取出来。
 */
object MiniAppSamples {
    private val pretty = Json { prettyPrint = true }

    private fun example(name: String): JsonObject {
        val path = "skills/miniapp-authoring/examples/$name.json"
        val text = MiniAppSamples::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("missing resource $path")
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun manifest(e: JsonObject): String = pretty.encodeToString(JsonObject.serializer(), e.getValue("manifest").jsonObject)

    private fun ui(e: JsonObject): String = e.getValue("files").jsonArray.map { it.jsonObject }
        .single { it.getValue("path").jsonPrimitive.content == "ui/index.html" }.getValue("content").jsonPrimitive.content

    private val ledger = example("ledger")
    private val priceWatch = example("price-watch")
    private val parcel = example("parcel-codes")

    /** 账本：记花销、按分类汇总，银行扣款通知自动记账。 */
    val LEDGER_JSON: String = manifest(ledger)
    val LEDGER_HTML: String = ui(ledger)

    /** 价格盯梢（设计稿 §17 第 2 个）：记要盯的商品，定时派 Mika 去看现价写进库，界面画价格走势。 */
    val PRICE_WATCH_JSON: String = manifest(priceWatch)
    val PRICE_WATCH_HTML: String = ui(priceWatch)

    /** 取件码面板（设计稿 §17 第 3 个）：从快递通知里取出取件码，取完划掉。 */
    val PARCEL_JSON: String = manifest(parcel)
    val PARCEL_HTML: String = ui(parcel)
}
