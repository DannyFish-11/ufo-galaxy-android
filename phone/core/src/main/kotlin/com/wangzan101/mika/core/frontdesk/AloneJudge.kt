package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Prompts
import kotlinx.coroutines.CancellationException

/**
 * 接着电脑时的辅助判断:这一句交代的事,手机单独就能从头做到尾不能。能就当场在手机上开工,不等电脑想完再派回来。
 * 由 [model](轻量模型)看意思,不认关键词;拿不准、判断不成都算不能,听电脑的。
 */
class AloneJudge(private val model: ChatModel, private val log: (String) -> Unit) {
    suspend fun canDo(request: String, prior: List<Turn>): Boolean {
        val earlier = prior.takeLast(EARLIER_TURNS).flatMap { turn ->
            listOf("user: " to turn.userText, "assistant: " to turn.outcome).filter { it.second.isNotBlank() }.map { it.first + it.second.trim().take(LINE_CHARS) }
        }.joinToString("\n")
        val input = "<earlier>\n$earlier\n</earlier>\n<request>\n$request\n</request>"
        return try {
            model.complete(Prompts.role("desk_phone_alone"), listOf(Message(Role.User, listOf(Part.Text(input)), Author.User)), emptyList())
                .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim().trim('`').uppercase() == "PHONE"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("phone-alone check skipped: ${e::class.simpleName}: ${e.message}")
            false
        }
    }

    private companion object {
        const val EARLIER_TURNS = 3
        const val LINE_CHARS = 300
    }
}
