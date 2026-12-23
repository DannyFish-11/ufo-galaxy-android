package com.wangzan101.mika.core.miniapp

/**
 * 一轮对话里 Mika 用小应用做成的一件事，对话页在回答下面画出来（设计稿 §8.4）：
 * [batch] 为 null 是存了这个小应用（建了或改了，画成小应用卡片），不为 null 是往里写了一批（画成「已记进<名字> · 撤销」）。
 * [name] 是当时的名字（小应用后来改名、删了，记录里照旧是当时的）。只给界面看，不进给模型的上文。
 */
@kotlinx.serialization.Serializable
data class MiniAppMark(val id: String, val name: String, val batch: Long? = null)
