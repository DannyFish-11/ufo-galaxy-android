package com.wangzan101.mika.core.miniapp

import java.io.File

/**
 * [SqlDb] 的契约检查，不依赖 JUnit：值类型归一、事务回滚、WAL 与外键、只读、截断计数、超时、VACUUM INTO、事务外 VACUUM。
 * 测试里的 `SqlDbContract`（core testFixtures，JVM 与真机 androidTest 共用）逐条调 [check]；
 * App 开发者菜单的「小应用库自检」调 [run]。加检查只加在这里，两边都跟着有。
 */
object SqlDbChecks {
    /** 检查没过；继承 [AssertionError]，JUnit 当失败而不是出错。 */
    class Failed(message: String) : AssertionError(message)

    private class Ctx(val dir: File, private val opener: SqlOpener) {
        fun db(name: String = "app.db", readOnly: Boolean = false) = opener.open(dir.resolve(name), readOnly)
    }

    private val CASES: Map<String, Ctx.() -> Unit> = linkedMapOf(
        "roundTripsTypes" to {
            db().use { db ->
                db.exec("CREATE TABLE t (i INTEGER, r REAL, s TEXT, n TEXT, b BLOB)")
                eq(1, db.exec("INSERT INTO t VALUES (?, ?, ?, ?, ?)", listOf(42L, 1.5, "你好", null, byteArrayOf(1, 2))))
                // 小整数在 JDBC 里读出来是 Integer，这里要归一成 Long
                db.exec("INSERT INTO t (i) VALUES (7)")
                val r = db.query("SELECT i, r, s, n, b FROM t ORDER BY rowid")
                eq(listOf("i", "r", "s", "n", "b"), r.columns)
                eq(listOf(42L, 1.5, "你好", null), r.rows[0].take(4))
                ensure((r.rows[0][4] as? ByteArray)?.contentEquals(byteArrayOf(1, 2)) == true) { "blob was ${r.rows[0][4]}" }
                eq(7L, r.rows[1][0])
                eq(2, r.total)
            }
        },
        "txRollsBackOnThrow" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x INTEGER)")
                val e = thrown {
                    db.tx {
                        db.exec("INSERT INTO t VALUES (1)")
                        // 内层直接并进外层，外层抛出时一起回滚
                        db.tx { db.exec("INSERT INTO t VALUES (2)") }
                        error("boom")
                    }
                }
                ensure(e is IllegalStateException) { "expected IllegalStateException but was $e" }
                eq(listOf(listOf<Any?>(0L)), db.query("SELECT count(*) FROM t").rows)
                eq(3, db.tx { db.exec("INSERT INTO t VALUES (3)"); 3 })
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT count(*) FROM t").rows)
            }
        },
        "opensInWalWithForeignKeysOff" to {
            db().use { db ->
                eq("wal", db.query("PRAGMA journal_mode").rows.single().single())
                eq(0L, db.query("PRAGMA foreign_keys").rows.single().single())
            }
        },
        "readOnlyRejectsWrites" to {
            db().use { it.exec("CREATE TABLE t (x INTEGER)"); it.exec("INSERT INTO t VALUES (1)") }
            db(readOnly = true).use { db ->
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT x FROM t").rows)
                ensure(thrown { db.exec("INSERT INTO t VALUES (2)") } is Exception) { "the read-only connection accepted a write" }
            }
            db().use { eq(1, it.query("SELECT x FROM t").total) }
        },
        "maxRowsKeepsTotal" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x INTEGER)")
                db.tx { repeat(120) { db.exec("INSERT INTO t VALUES (?)", listOf(it)) } }
                val r = db.query("SELECT x FROM t ORDER BY x", maxRows = 50)
                eq(50, r.rows.size)
                eq(120, r.total)
                eq(49L, r.rows.last().single())
            }
        },
        "timeoutThrowsSqlTimeout" to {
            db().use { db ->
                val sql = "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 1000000000) SELECT count(*) FROM c"
                val start = System.nanoTime()
                val e = thrown { db.query(sql, timeoutMs = 200) }
                ensure(e is SqlTimeout) { "expected SqlTimeout but was $e" }
                val ms = (System.nanoTime() - start) / 1_000_000
                ensure(ms < 1500) { "took $ms ms" }
                // 中断过的连接照常能用
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT 1").rows)
            }
        },
        "vacuumIntoCopies" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x TEXT)")
                db.exec("INSERT INTO t VALUES ('a')")
                db.checkpoint()
                db.vacuumInto(dir.resolve("snap.db"))
            }
            db("snap.db", readOnly = true).use { eq(listOf(listOf<Any?>("a")), it.query("SELECT x FROM t").rows) }
        },
        // 导出时在拷出来的库上最后跑一次 VACUUM（事务外）；带结果行的 PRAGMA 也能经 exec 跑
        "vacuumAndPragmaRunThroughExec" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x TEXT)")
                db.exec("INSERT INTO t VALUES ('a')")
                db.exec("DELETE FROM t")
                db.exec("INSERT INTO t VALUES ('b')")
                // 返回值不比：sqlite-jdbc 对 VACUUM 报的是上一条写入的改动行数
                db.exec("VACUUM")
                db.exec("PRAGMA wal_checkpoint(TRUNCATE)")
                eq(listOf(listOf<Any?>("b")), db.query("SELECT x FROM t").rows)
            }
        },
    )

    /** 全部检查的名字，按顺序。 */
    val names: List<String> get() = CASES.keys.toList()

    /** 在空目录 [dir] 里跑一条检查；没过抛 [Failed]，库本身抛的异常原样抛出。 */
    fun check(name: String, opener: SqlOpener, dir: File) {
        val case = CASES[name] ?: throw IllegalArgumentException("no check named $name")
        Ctx(dir, opener).case()
    }

    /** 每条检查各用 [dir] 下一个新目录，跑完删掉；返回「名字: 原因」，空列表即全部通过。 */
    fun run(opener: SqlOpener, dir: File): List<String> {
        dir.deleteRecursively()
        return try {
            names.mapNotNull { name ->
                val d = dir.resolve(name).apply { mkdirs() }
                try {
                    check(name, opener, d)
                    null
                } catch (e: Throwable) {
                    "$name: ${if (e is Failed) e.message else e.toString()}"
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun ensure(ok: Boolean, what: () -> String) {
        if (!ok) throw Failed(what())
    }

    private fun eq(expected: Any?, actual: Any?) = ensure(expected == actual) { "expected $expected but was $actual" }

    private inline fun thrown(block: () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: Throwable) {
        e
    }
}
