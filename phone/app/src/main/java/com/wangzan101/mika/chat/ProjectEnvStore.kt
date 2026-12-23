package com.wangzan101.mika.chat

import com.wangzan101.mika.cap.sandbox.ProcRunner
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files

/**
 * 项目级环境变量:项目里每个对话、它派出的任务和子任务在沙箱里跑的命令(一次性命令、后台命令、MCP 进程、终端)都带上。
 * 值多半是密钥,整份加密存在 `files/projects/env/<项目>.bin`;只经进程环境进沙箱,不进命令行、不写日志。
 * 名字按 [ProcRunner.isAllowedEnvName] 校验,Mika 自己填的那些(PATH、HOME、代理……)不能改。
 */
class ProjectEnvStore(private val dir: File, private val cipher: KeyCipher) {
    private val cache = HashMap<String, Map<String, String>>()

    @Synchronized
    fun get(projectId: String): Map<String, String> {
        if (!ProjectStore.isValidId(projectId)) return emptyMap()
        cache[projectId]?.let { return it }
        val read = runCatching {
            val f = file(projectId).takeIf { it.isFile } ?: return@runCatching emptyMap()
            val o = Json.parseToJsonElement(String(cipher.decrypt(f.readBytes()), Charsets.UTF_8)) as JsonObject
            o.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }.toMap()
        }.getOrDefault(emptyMap())
        cache[projectId] = read
        return read
    }

    /** 整份换成 [vars];空表删掉文件。名字或值不合法时整份不存,返回失败(消息里是第一个不合法的名字)。 */
    @Synchronized
    fun set(projectId: String, vars: Map<String, String>): Result<Unit> = runCatching {
        require(ProjectStore.isValidId(projectId)) { "invalid project id" }
        vars.forEach { (k, v) ->
            require(ProcRunner.isAllowedEnvName(k)) { k }
            require('\u0000' !in v) { k }
        }
        val f = file(projectId)
        if (vars.isEmpty()) {
            Files.deleteIfExists(f.toPath())
        } else {
            dir.mkdirs()
            val plain = JsonObject(vars.mapValues { JsonPrimitive(it.value) }).toString().toByteArray(Charsets.UTF_8)
            AtomicFiles.write(f, cipher.encrypt(plain), durable = true)
        }
        cache[projectId] = vars.toMap()
    }

    @Synchronized
    fun delete(projectId: String) {
        if (!ProjectStore.isValidId(projectId)) return
        cache.remove(projectId)
        file(projectId).delete()
    }

    private fun file(projectId: String) = File(dir, "$projectId.bin")

    companion object {
        internal const val DIRECTORY = "projects/env"
        internal const val KEY_ALIAS = "mika-project-env"

        internal fun isEnvironmentFile(relativePath: String): Boolean =
            relativePath.startsWith("$DIRECTORY/") && relativePath.endsWith(".bin") &&
                ProjectStore.isValidId(relativePath.removePrefix("$DIRECTORY/").removeSuffix(".bin"))

        /**
         * 编辑框里的文字解析成变量:每行 `名字=值`,空行和 `#` 开头的行跳过,名字两边的空白去掉、值原样保留。
         * 有一行不合法就返回失败,消息是那一行的行号(从 1 起)。
         */
        fun parse(text: String): Result<Map<String, String>> = runCatching {
            val out = LinkedHashMap<String, String>()
            text.lines().forEachIndexed { i, line ->
                if (line.isBlank() || line.trimStart().startsWith("#")) return@forEachIndexed
                val eq = line.indexOf('=')
                val name = if (eq > 0) line.substring(0, eq).trim() else ""
                require(ProcRunner.isAllowedEnvName(name)) { (i + 1).toString() }
                out[name] = line.substring(eq + 1)
            }
            out
        }

        fun format(vars: Map<String, String>): String = vars.entries.joinToString("\n") { "${it.key}=${it.value}" }
    }
}
