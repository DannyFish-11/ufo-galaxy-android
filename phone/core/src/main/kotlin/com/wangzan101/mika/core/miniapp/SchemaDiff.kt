package com.wangzan101.mika.core.miniapp

import java.time.ZoneId

/** 清单补丁里的 move：[table] 表的列 [from] 改名为 [to]。迁移按这个改列名，不靠猜。 */
data class Rename(val table: String, val from: String, val to: String)

/** 迁移的一步。 */
sealed interface SchemaStep {
    data class AddTable(val name: String, val decl: TableDecl) : SchemaStep

    /** ALTER TABLE … ADD COLUMN；旧行补上常量缺省值。 */
    data class AddColumn(val table: String, val column: String, val decl: ColumnDecl) : SchemaStep

    /** 建新表 → 拷数据 → 删旧表 → 改名。[renames] 是旧列名 → 新列名，[dropped] 是不再保留的旧列。 */
    data class Rebuild(val table: String, val decl: TableDecl, val renames: Map<String, String>, val dropped: List<String>) : SchemaStep

    data class DropTable(val name: String) : SchemaStep
}

/**
 * 一处会丢数据的变化，要先问过用户。[what] 形如 `entries.note`、`entries`、`entries.amount type money→text`、
 * `entries.category values -零食`；[rowsWithValue] 是受影响的行数。
 */
data class Destructive(val what: String, val rowsWithValue: Int)

data class SchemaPlan(val steps: List<SchemaStep>, val destructive: List<Destructive>)

/**
 * 新旧清单的表结构差异（设计稿 §11.3）。加表、加列自动迁移；删列、删表、改类型、枚举删值记成 [Destructive]；
 * 必填改选填、枚举加值、改缺省值库里不用动。系统 SQLite 没有 DROP COLUMN、RENAME COLUMN，改名、删列、改类型一律重建表。
 */
object SchemaDiff {
    private val INTERNAL_COLUMNS = listOf("_id", "_created", "_updated", "_source")

    /**
     * 算出从 [old] 到 [new] 要做的步骤和会丢的数据（行数从 [db] 现查）。[renames] 指向不存在的表或列时抛 IllegalArgumentException。
     * 库里还留着清单里没有的表或列时（回退到子集结构后会这样），要加回同名的表或列改为重建，旧数据跟着回来。
     */
    fun plan(old: MiniAppManifest, new: MiniAppManifest, renames: List<Rename>, db: SqlDb): SchemaPlan {
        val byTable = renames.filter { it.from != it.to }.groupBy { it.table }
        byTable.forEach { (table, list) -> checkRenames(old, new, table, list) }
        val steps = mutableListOf<SchemaStep>()
        val destructive = mutableListOf<Destructive>()
        new.tables.forEach { (name, decl) ->
            val physical = columnTypes(db, name)
            val oldDecl = old.tables[name]
            if (oldDecl == null) {
                steps += if (physical.isEmpty()) SchemaStep.AddTable(name, decl) else SchemaStep.Rebuild(name, decl, emptyMap(), emptyList())
                return@forEach
            }
            val tableRenames = byTable[name].orEmpty().associate { it.from to it.to }
            val renamedFrom = tableRenames.entries.associate { (from, to) -> to to from }
            val sources = mutableSetOf<String>()
            val added = mutableListOf<String>()
            var typeChanged = false
            decl.columns.forEach { (col, d) ->
                val source = renamedFrom[col] ?: col.takeIf { it in oldDecl.columns && it !in tableRenames }
                if (source == null) {
                    added += col
                    return@forEach
                }
                sources += source
                val was = oldDecl.columns.getValue(source)
                when {
                    was.type != d.type -> {
                        typeChanged = true
                        destructive += Destructive("$name.$col type ${was.type}→${d.type}", countNotNull(db, name, source))
                    }
                    d.type == ColType.enum -> {
                        val removed = was.values.filter { it !in d.values }
                        if (removed.isNotEmpty()) {
                            destructive += Destructive("$name.$col values " + removed.joinToString(" ") { "-$it" }, countIn(db, name, source, removed))
                        }
                    }
                }
            }
            // 旧列没被新表的任何一列接过去就算删掉：包括别的列改名改到它的名字上、把它原来的值盖掉的情况。
            // 回退后库里留着的隐藏列被改名占了名字，同样会丢
            val dropped = oldDecl.columns.keys.filter { it !in sources } +
                physical.keys.filter { it !in oldDecl.columns && it in renamedFrom }
            dropped.forEach { destructive += Destructive("$name.$it", countNotNull(db, name, it)) }
            val leftover = added.any { it in physical }
            if (tableRenames.isNotEmpty() || dropped.isNotEmpty() || typeChanged || leftover) {
                steps += SchemaStep.Rebuild(name, decl, tableRenames, dropped)
            } else {
                added.forEach { steps += SchemaStep.AddColumn(name, it, decl.columns.getValue(it)) }
            }
        }
        old.tables.keys.filter { it !in new.tables }.forEach { name ->
            steps += SchemaStep.DropTable(name)
            destructive += Destructive(name, count(db, "SELECT count(*) FROM ${SchemaSql.quote(name)}"))
        }
        return SchemaPlan(steps, destructive)
    }

    /**
     * 在一个事务里做完 [plan] 的全部步骤并把 _mika_meta 的 schema_version 加 1；任何一步抛出就整体回滚，
     * 不留半截的 `<表>__new`。[db] 要已经 [SchemaSql.init] 过。缺省值里的本地时间按 [zone] 解释。
     */
    fun apply(db: SqlDb, plan: SchemaPlan, zone: ZoneId = ZoneId.systemDefault()) {
        if (plan.steps.isEmpty()) return
        db.tx {
            plan.steps.forEach { step ->
                when (step) {
                    is SchemaStep.AddTable -> db.exec(SchemaSql.createTable(step.name, step.decl))
                    is SchemaStep.AddColumn -> {
                        val t = SchemaSql.quote(step.table)
                        val c = SchemaSql.quote(step.column)
                        db.exec("ALTER TABLE $t ADD COLUMN $c ${SchemaSql.sqlType(step.decl.type)}")
                        backfill(step.decl, zone)?.let { db.exec("UPDATE $t SET $c = ?", listOf(it)) }
                    }
                    is SchemaStep.Rebuild -> rebuild(db, step, zone)
                    is SchemaStep.DropTable -> {
                        BatchNumbers.recordTableDrop(db, step.name)
                        db.exec("DROP TABLE ${SchemaSql.quote(step.name)}")
                    }
                }
            }
            db.exec("UPDATE _mika_meta SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT) WHERE key = 'schema_version'")
        }
    }

    /**
     * 建 `<表>__new` → 按新类型拷过去（内部列原样）→ 删旧表 → 改名；AUTOINCREMENT 的序号也接上，删过的 _id 不会被再用。
     * 库里有、新清单里没有、也没被删或改名用掉的列（回退到子集结构后留下的，设计稿 §11.4）按原存储类型接在声明的列后面一起带过去。
     */
    private fun rebuild(db: SqlDb, step: SchemaStep.Rebuild, zone: ZoneId) {
        val table = step.table
        val tmp = "${table}__new"
        val physical = columnTypes(db, table)
        val renamedFrom = step.renames.entries.associate { (from, to) -> to to from }
        val exprs = INTERNAL_COLUMNS.map(SchemaSql::quote).toMutableList()
        val args = mutableListOf<Any?>()
        val sources = mutableSetOf<String>()
        step.decl.columns.forEach { (col, d) ->
            val source = renamedFrom[col] ?: col.takeIf { it in physical && it !in step.renames }
            source?.let(sources::add)
            val type = SchemaSql.sqlType(d.type)
            exprs += when {
                source == null -> "?".also { args += backfill(d, zone) }
                // 存储类型没变就原样拷，免得 CAST 把旧数据（如整数列里的小数）截掉
                physical[source].equals(type, ignoreCase = true) -> SchemaSql.quote(source)
                else -> "CAST(${SchemaSql.quote(source)} AS $type)"
            }
        }
        val kept = physical.keys.filter {
            it !in INTERNAL_COLUMNS && it !in sources && it !in step.dropped && it !in step.decl.columns
        }
        exprs += kept.map(SchemaSql::quote)
        val targets = INTERNAL_COLUMNS + step.decl.columns.keys + kept
        db.exec(SchemaSql.createTable(tmp, step.decl))
        kept.forEach { db.exec("ALTER TABLE ${SchemaSql.quote(tmp)} ADD COLUMN ${SchemaSql.quote(it)} ${physical.getValue(it)}") }
        db.exec(
            "INSERT INTO ${SchemaSql.quote(tmp)} (${targets.joinToString(", ", transform = SchemaSql::quote)}) " +
                "SELECT ${exprs.joinToString(", ")} FROM ${SchemaSql.quote(table)}",
            args,
        )
        val seq = db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", listOf(table)).rows.firstOrNull()?.single()
        db.exec("DROP TABLE ${SchemaSql.quote(table)}")
        db.exec("ALTER TABLE ${SchemaSql.quote(tmp)} RENAME TO ${SchemaSql.quote(table)}")
        if (seq != null) {
            db.exec("DELETE FROM sqlite_sequence WHERE name = ?", listOf(table))
            db.exec("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)", listOf(table, seq))
        }
    }

    /**
     * 新加的列给旧行补的值：常量缺省值照 [Values.defaultOf] 换算（不合法就抛，迁移整体回滚）；
     * 随写入时刻变的缺省值（time 的 "now"、"today"，date 的 "today"，见 [Values.defaultDependsOnNow]）指写入那一刻（或那天），
     * 旧行不知道，留空不编造。
     */
    private fun backfill(d: ColumnDecl, zone: ZoneId): Any? {
        if (d.default == null || Values.defaultDependsOnNow(d, zone)) return null
        // 走到这里的缺省值和「现在」无关，nowMs 用不上
        return Values.defaultOf(d, nowMs = 0L, zone = zone)
    }

    private fun checkRenames(old: MiniAppManifest, new: MiniAppManifest, table: String, list: List<Rename>) {
        val before = requireNotNull(old.tables[table]) { "rename: no table \"$table\" in the old manifest" }
        val after = requireNotNull(new.tables[table]) { "rename: no table \"$table\" in the new manifest" }
        list.forEach { r ->
            require(r.from in before.columns) { "rename $table.${r.from}: no such column in the old manifest" }
            require(r.to in after.columns) { "rename $table.${r.to}: no such column in the new manifest" }
        }
        require(list.map { it.from }.toSet().size == list.size) { "rename $table: a column is renamed twice" }
        require(list.map { it.to }.toSet().size == list.size) { "rename $table: two columns renamed to the same name" }
    }

    /** 库里这张表现有的列名 → 声明的 SQL 类型；表不存在时为空。 */
    private fun columnTypes(db: SqlDb, table: String): Map<String, String> =
        db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
            val name = r.columns.indexOf("name")
            val type = r.columns.indexOf("type")
            r.rows.associate { it[name] as String to it[type] as String }
        }

    private fun countNotNull(db: SqlDb, table: String, col: String) =
        count(db, "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IS NOT NULL")

    private fun countIn(db: SqlDb, table: String, col: String, values: List<String>) = count(
        db,
        "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IN (${values.joinToString(", ") { "?" }})",
        values,
    )

    private fun count(db: SqlDb, sql: String, args: List<Any?> = emptyList()): Int =
        (db.query(sql, args).rows.single().single() as Long).toInt()
}
