package com.wangzan101.mika.task

/** 文件账本里已结束记录默认保留的条数（运行、送达、子任务账本共用）。 */
internal const val LEDGER_MAX_ENDED = 500

/**
 * 保留所有未结束的记录和最近 [maxEnded] 条已结束的记录。账本只增不减会让每次状态变化都重写越来越大的文件；
 * 已结束的按 [records] 的插入顺序留新删旧，刚保存的 [justSaved] 无论在哪个位置都保留，写盘和内存才不会分叉。
 */
internal fun <K, V> retainRecent(
    records: Map<K, V>,
    maxEnded: Int,
    justSaved: Collection<K>,
    isEnded: (V) -> Boolean,
): LinkedHashMap<K, V> {
    val ended = records.filterValues(isEnded).keys
    val excess = ended.size - maxEnded
    if (excess <= 0) return LinkedHashMap(records)
    val keep = justSaved.toHashSet()
    val dropped = ended.asSequence().filter { it !in keep }.take(excess).toHashSet()
    return LinkedHashMap<K, V>().apply {
        records.forEach { (id, value) -> if (id !in dropped) put(id, value) }
    }
}
