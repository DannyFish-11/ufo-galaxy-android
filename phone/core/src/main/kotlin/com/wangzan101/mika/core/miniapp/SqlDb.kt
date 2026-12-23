package com.wangzan101.mika.core.miniapp

import java.io.Closeable
import java.io.File

/**
 * 一个小应用的 SQLite 库。核心只认这个接口：App 里由安卓系统的 SQLite 实现，
 * JVM 测试里用 testFixtures 的 JdbcSqlDb。打开时都是 WAL、外键关闭。
 */
interface SqlDb : Closeable {
    /** 执行一条不取行的语句（建表、写入、PRAGMA 设置），返回改动的行数；不改行的语句返回 0。 */
    fun exec(sql: String, args: List<Any?> = emptyList()): Int

    /**
     * 取行。最多留 [maxRows] 行，[SqlRows.total] 仍是不截断时的总行数。
     * 给了 [timeoutMs] 时到点中断并抛 [SqlTimeout]。
     */
    fun query(sql: String, args: List<Any?> = emptyList(), maxRows: Int = Int.MAX_VALUE, timeoutMs: Long? = null): SqlRows

    /** 在一个事务里跑 [block]，抛出就整体回滚。可嵌套：内层直接并进外层执行。 */
    fun <T> tx(block: () -> T): T

    /** 把整个库拷成一个独立的库文件（快照、导出用）；[target] 不能已存在且非空，也不能在 [tx] 里调用。 */
    fun vacuumInto(target: File)

    /** 把 WAL 里的内容写回主库文件。 */
    fun checkpoint()
}

/** 查询结果。值只有 Long、Double、String、ByteArray、null 这几种；[total] 是不截断时的行数。 */
data class SqlRows(val columns: List<String>, val rows: List<List<Any?>>, val total: Int)

/** 查询超过时限被中断。 */
class SqlTimeout : Exception()

/** 按文件打开一个库；[readOnly] 的连接写不进去（由连接本身保证）。 */
fun interface SqlOpener {
    fun open(file: File, readOnly: Boolean): SqlDb
}
