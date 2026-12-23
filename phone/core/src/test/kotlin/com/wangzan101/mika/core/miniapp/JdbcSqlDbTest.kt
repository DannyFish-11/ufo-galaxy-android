package com.wangzan101.mika.core.miniapp

import java.io.File

/** JVM 上的库实现跑 [SqlDbContract]。 */
class JdbcSqlDbTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcOpener.open(file, readOnly)
}
