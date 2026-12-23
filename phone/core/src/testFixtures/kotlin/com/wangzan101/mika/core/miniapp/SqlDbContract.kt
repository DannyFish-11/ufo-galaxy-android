package com.wangzan101.mika.core.miniapp

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [SqlDb] 的契约：检查本身在 core 的 [SqlDbChecks]（App 的「小应用库自检」也跑它），这里每条一个测试。
 * JVM 上 JdbcSqlDb 继承它（core 与 app 的单测），真机上 AndroidSqlDb 由 app 的 androidTest 继承它。
 */
abstract class SqlDbContract {
    @get:Rule val tmp = TemporaryFolder()

    /** 按文件打开一个库，[readOnly] 的连接写不进去。 */
    abstract fun open(file: File, readOnly: Boolean): SqlDb

    private fun check(name: String) = SqlDbChecks.check(name, SqlOpener(::open), tmp.newFolder(name))

    @Test fun roundTripsTypes() = check("roundTripsTypes")
    @Test fun txRollsBackOnThrow() = check("txRollsBackOnThrow")
    @Test fun opensInWalWithForeignKeysOff() = check("opensInWalWithForeignKeysOff")
    @Test fun readOnlyRejectsWrites() = check("readOnlyRejectsWrites")
    @Test fun maxRowsKeepsTotal() = check("maxRowsKeepsTotal")
    @Test fun timeoutThrowsSqlTimeout() = check("timeoutThrowsSqlTimeout")
    @Test fun vacuumIntoCopies() = check("vacuumIntoCopies")
    @Test fun vacuumAndPragmaRunThroughExec() = check("vacuumAndPragmaRunThroughExec")

    /** [SqlDbChecks] 加了检查而这里没加测试时提醒：每条检查都要有同名测试。 */
    @Test fun everyCheckHasATest() {
        val tests = SqlDbContract::class.java.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.map { it.name }.toSet()
        assertEquals(emptyList<String>(), SqlDbChecks.names.filter { it !in tests })
    }
}
