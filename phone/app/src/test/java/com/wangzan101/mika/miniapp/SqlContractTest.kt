package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.JdbcSqlDb
import com.wangzan101.mika.core.miniapp.SqlDb
import com.wangzan101.mika.core.miniapp.SqlDbChecks
import com.wangzan101.mika.core.miniapp.SqlDbContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * 库契约在 app 的单测里也能编译、跑通（JdbcSqlDb）。AndroidSqlDb 要真机的系统 SQLite：
 * androidTest 的 AndroidSqlContractTest 跑同一份契约，开发者菜单的「小应用库自检」跑同一份 [SqlDbChecks]。
 */
class SqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcSqlDb(file, readOnly)

    /** 自检用的 [SqlDbChecks.run]：全过时返回空，跑完把目录删掉。 */
    @Test fun selfTestRunPassesOnJdbcAndCleansUp() {
        val dir = tmp.root.resolve("selftest")
        assertEquals(emptyList<String>(), SqlDbChecks.run(JdbcOpener, dir))
        assertFalse(dir.exists())
    }
}
