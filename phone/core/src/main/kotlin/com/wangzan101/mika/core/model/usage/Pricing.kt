package com.wangzan101.mika.core.model.usage

import com.wangzan101.mika.core.model.Usage
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import okhttp3.OkHttpClient
import java.math.BigDecimal
import java.time.Instant

/**
 * 一次任务的费用估算:[min]–[max] 按 [currency] 保留原始精度(时段不确定时是区间),没有可估的调用时金额为空;
 * [partial]:有调用没算进去(没报用量、价目表里没有这个模型、走的服务商没有价目……)。
 * 旧记录只有 DeepSeek 的人民币金额(minCny / maxCny),照旧读出。
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TaskCost(
    @JsonNames("minCny") val min: String? = null,
    @JsonNames("maxCny") val max: String? = null,
    val partial: Boolean = false,
    val currency: String = "CNY",
)

/** 每百万 token 的单价:缓存命中的输入、未命中的输入、输出。 */
data class Rates(val hit: BigDecimal, val miss: BigDecimal, val output: BigDecimal) {
    fun cost(hitTokens: Long, missTokens: Long, outputTokens: Long): BigDecimal =
        (hit * hitTokens.toBigDecimal() + miss * missTokens.toBigDecimal() + output * outputTokens.toBigDecimal()).movePointLeft(6)
}

/** 一份价目:某个模型在某个时段([Tariff.bucket])可能的最低与最高单价;没有这个模型为 null。 */
fun interface PriceTable {
    fun rates(model: String, bucket: Int): Pair<Rates, Rates>?
}

/**
 * 一家服务商怎么计价:认哪些接口地址、用什么币种、调用时刻落在哪个计价时段(同一时段价格区间相同),价目表从哪来。
 * 新服务商加一个实现、登记进 [Tariffs.all] 即可。
 */
interface Tariff {
    val id: String
    val currency: String
    /** [baseUrl] 是这家服务商官方的接口(只认官方地址:中转的价格不一样)。 */
    fun matches(baseUrl: String): Boolean
    fun bucket(time: Instant): Int = 0
    /** 取价目表的来源;读不到时为 null。 */
    fun source(http: OkHttpClient): PriceSource
}

fun interface PriceSource {
    suspend fun table(): PriceTable?
}

object Tariffs {
    val all: List<Tariff> = listOf(DeepSeekTariff)

    fun forEndpoint(baseUrl: String): Tariff? = all.firstOrNull { it.matches(baseUrl) }
}

/** 各家价目表的来源,一个进程一份(各自缓存)。 */
class PriceBook(http: OkHttpClient) {
    private val sources = Tariffs.all.associate { it.id to it.source(http) }

    suspend fun table(tariffId: String): PriceTable? = sources[tariffId]?.table()
}

/** 一次任务的用量:只按计价、模型和时段累计数字,不为长任务保留逐次调用数据。 */
class RunCost {
    private data class Key(val tariff: String, val model: String, val bucket: Int)
    private data class Tokens(var hit: Long = 0, var miss: Long = 0, var output: Long = 0)
    private val calls = mutableMapOf<Key, Tokens>()
    private var currency: String? = null
    private val tariffs = linkedSetOf<String>()
    private var partial = false

    /** [tariff] 为 null:这次调用的服务商没有价目,记成没算进去。 */
    @Synchronized
    internal fun add(tariff: Tariff?, model: String, time: Instant, usage: Usage?, httpAttempts: Int) {
        if (httpAttempts <= 0) return
        if (tariff == null) {
            partial = true
            return
        }
        // 一次任务只按一种币种合计,别的币种的调用算没算进去
        if (currency != null && currency != tariff.currency) {
            partial = true
            return
        }
        currency = tariff.currency
        tariffs += tariff.id
        if (httpAttempts > 1) partial = true
        if (usage == null || usage.outputTokens < 0 || usage.cachedInputTokens !in 0..usage.inputTokens) {
            partial = true
            return
        }
        val tokens = calls.getOrPut(Key(tariff.id, model, tariff.bucket(time))) { Tokens() }
        tokens.hit += usage.cachedInputTokens.toLong()
        tokens.miss += (usage.inputTokens - usage.cachedInputTokens).toLong()
        tokens.output += usage.outputTokens.toLong()
    }

    /** 有算进来的用量的计价(要去取它们的价目表)。 */
    @Synchronized
    fun tariffsWithUsage(): Set<String> = calls.keys.mapTo(linkedSetOf()) { it.tariff }

    /** [tables]:计价 → 价目表(取不到为 null)。没用过有价目的服务商为 null。 */
    @Synchronized
    fun estimate(tables: Map<String, PriceTable?>): TaskCost? {
        val unit = currency ?: return null
        var low: BigDecimal? = null
        var high: BigDecimal? = null
        var incomplete = partial
        for ((key, tokens) in calls) {
            val rates = tables[key.tariff]?.rates(key.model, key.bucket)
            if (rates == null) {
                incomplete = true
                continue
            }
            val a = rates.first.cost(tokens.hit, tokens.miss, tokens.output)
            val b = rates.second.cost(tokens.hit, tokens.miss, tokens.output)
            low = (low ?: BigDecimal.ZERO) + minOf(a, b)
            high = (high ?: BigDecimal.ZERO) + maxOf(a, b)
        }
        return TaskCost(low?.stripTrailingZeros()?.toPlainString(), high?.stripTrailingZeros()?.toPlainString(), incomplete, unit)
    }
}
