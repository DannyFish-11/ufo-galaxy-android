package com.wangzan101.mika.capsule

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat

/**
 * 点开空闲图标时卡片接着哪个对话(纯逻辑):用户此刻在的那个([current],见 [CurrentChat];在胶囊里说过的也算,见 [started]);没有记录时接着
 * 调用方读出来的最近那个([recent],进程刚起来、旧版本没有记录时才有);两个都没有就是一张新对话卡片。
 *
 * [title] 给出对话 [CurrentChat.Open.id] 的标题(用户起的或第一句话),还没有时返回 null。
 */
object CapsuleIdle {
    fun chat(current: CurrentChat?, recent: CardView.Chat?, title: (String) -> String? = { null }): CardView.Chat = when (current) {
        null -> recent ?: CardView.Chat(null)
        CurrentChat.Fresh -> CardView.Chat(null, fresh = true)
        // 记着它是「用户此刻在的那个」:别的对话里已结束、还挂着的结果不把卡片抢过去(见 [CapsuleCards.of])
        is CurrentChat.Open -> CardView.Chat(current.id, title = title(current.id), current = true)
    }

    /**
     * 在胶囊里开始或接着说对话 [conversationId] 时,把它记为用户此刻在的对话:下次点开空闲图标接着它,
     * 不回到 App 里上次打开的那个。写不进去不影响发送。
     */
    fun started(store: ConversationStore, conversationId: String) {
        runCatching { store.setCurrent(CurrentChat.Open(conversationId)) }
    }
}
