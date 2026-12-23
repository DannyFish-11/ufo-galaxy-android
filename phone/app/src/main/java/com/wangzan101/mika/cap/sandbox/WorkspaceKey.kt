package com.wangzan101.mika.cap.sandbox

/**
 * 沙箱工作区标识:要么归属单条对话([Conversation]),要么归属整个项目([Project])。
 *
 * 对话与内置固定工作区(`self-check`、`mcp-settings`)沿用原 ID 作为传输标识([wire]),
 * 宿主目录为 `c-<id>`(或 `h-<hash>`);项目工作区使用 `p:<id>` 作为传输标识,宿主目录为 `p-<id>`。
 * 合法对话编号不含 `:`,两者在磁盘目录和序列化键上不会撞名。
 */
sealed interface WorkspaceKey {
    val wire: String

    data class Conversation(val id: String) : WorkspaceKey {
        override val wire: String get() = id
    }

    data class Project(val id: String) : WorkspaceKey {
        init {
            require(isValidProjectId(id)) { "invalid project workspace id: $id" }
        }

        override val wire: String get() = "$PROJECT_PREFIX$id"
    }

    companion object {
        private const val PROJECT_PREFIX = "p:"
        private val PROJECT_ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** 项目编号的写法:只用字母、数字、`-`、`_`,不超过 64 个字;同时是项目工作区的目录名,不含 `:` 和路径分隔符。 */
        fun isValidProjectId(id: String?): Boolean = id != null && PROJECT_ID.matches(id)

        fun parse(wire: String): WorkspaceKey =
            if (wire.startsWith(PROJECT_PREFIX)) {
                val id = wire.removePrefix(PROJECT_PREFIX)
                if (isValidProjectId(id)) Project(id) else Conversation(wire)
            } else {
                Conversation(wire)
            }
    }
}
