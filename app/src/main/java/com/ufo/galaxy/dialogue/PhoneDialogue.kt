package com.ufo.galaxy.dialogue

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 手机手里的那份对话上下文。
 *
 * 跨设备开着、连着中心时,上下文以中心的对话主线为准(电脑、手表、手机同一份),这里跟着记一份;
 * 关了跨设备或断了网,手机自己的模型就接着这一份说下去。回来时把中心还没听过的几句([unshared])交过去。
 *
 * 主界面和悬浮窗用的是同一个(应用级,界面关掉再开还在);重启应用后从 [store] 读回来。线程安全。
 */
class PhoneDialogue(
    private val store: Store? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 存一段文本、读一段文本(生产是 SharedPreferences)。 */
    interface Store {
        fun load(): String?
        fun save(text: String)
    }

    /**
     * 一句话。[role] 是 `user` / `assistant` / `system`(系统记的一笔,如中心交还时还没做完的事)。
     * [shared] = 中心已经有这一句。
     */
    data class Turn(val role: String, val text: String, val ts: Long, val shared: Boolean = false)

    private val turns = ArrayDeque<Turn>()

    init {
        val saved = runCatching {
            store?.load()?.takeIf { it.isNotBlank() }?.let { gson.fromJson<List<Turn>>(it, LIST) }
        }.getOrNull().orEmpty()
        turns.addAll(saved.takeLast(MAX_TURNS))
    }

    @Synchronized
    fun add(role: String, text: String, shared: Boolean) {
        val said = text.trim()
        if (said.isEmpty()) return
        // 时间戳要各不相同:中心按「角色 + 时间 + 内容」认重复
        val ts = maxOf(clock(), (turns.lastOrNull()?.ts ?: 0L) + 1)
        turns.addLast(Turn(role, said.take(MAX_CHARS), ts, shared))
        while (turns.size > MAX_TURNS) turns.removeFirst()
        persist()
    }

    /** 最近 [n] 句,旧的在前。 */
    @Synchronized
    fun recent(n: Int = MAX_TURNS): List<Turn> = turns.toList().takeLast(n)

    /** 中心还没听过的(手机自己说、自己答的那几句)。 */
    @Synchronized
    fun unshared(): List<Turn> = turns.filter { !it.shared && it.role != ROLE_SYSTEM }

    /** [upTo] 及以前的都交给中心了。 */
    @Synchronized
    fun markShared(upTo: Long) {
        for (i in turns.indices) if (turns[i].ts <= upTo && !turns[i].shared) turns[i] = turns[i].copy(shared = true)
        persist()
    }

    /**
     * 中心把上下文交还回来:[returned] 是主线上最近的几句(可能是在电脑或手表上说的),手机没有的补进来。
     *
     * 主线是准的那一份,所以按它的顺序放在最后;手机已经有的同一句不重复。
     */
    @Synchronized
    fun takeBack(returned: List<Pair<String, String>>, openItems: Int) {
        val fresh = returned.map { (role, text) -> role to text.trim().take(MAX_CHARS) }.filter { it.second.isNotEmpty() }
        if (fresh.isNotEmpty()) {
            // 中心交还时每句截到 500 字:按开头比,长的那份留手机自己的
            val kept = fresh.map { (role, text) ->
                turns.lastOrNull { it.role == role && it.text.startsWith(text.take(MATCH_CHARS)) }?.text ?: text
            }
            turns.removeAll { t -> fresh.any { (role, text) -> t.role == role && t.text.startsWith(text.take(MATCH_CHARS)) } }
            fresh.forEachIndexed { i, (role, _) ->
                turns.addLast(Turn(role, kept[i], maxOf(clock(), (turns.lastOrNull()?.ts ?: 0L) + 1), shared = true))
            }
        }
        if (openItems > 0) {
            turns.addLast(
                Turn(ROLE_SYSTEM, "交还时中心那边还有 $openItems 件交给手机的事没有结果。", maxOf(clock(), (turns.lastOrNull()?.ts ?: 0L) + 1), true)
            )
        }
        while (turns.size > MAX_TURNS) turns.removeFirst()
        persist()
    }

    private fun persist() {
        runCatching { store?.save(gson.toJson(turns.toList(), LIST)) }
    }

    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_SYSTEM = "system"
        const val MAX_TURNS = 40
        const val MAX_CHARS = 2000
        private const val MATCH_CHARS = 200
        private val gson = Gson()
        private val LIST = object : TypeToken<List<Turn>>() {}.type
    }
}
