package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBackgroundTest {
    private val asked = mutableListOf<String>()
    private val background = deskBackground({ emptyList() }) { q -> asked += q; "- 用户不吃辣" }

    // 实时通话没有每轮的背景附注:开场画一次,任务板之外带上按这条会话最近一句用户原话检索的记忆
    @Test fun theOpeningCarriesMemoryForTheLatestUserWords() = runBlocking {
        val prior = listOf(
            Turn("帮我订日料", "好", DeskTurn.STATUS),
            Turn("明天订个川菜馆", "好", DeskTurn.STATUS),
            Turn("", "订好了", DeskTurn.REPORT_STATUS),
        )
        val opening = background.opening(prior)!!
        assertEquals(listOf("明天订个川菜馆"), asked)
        assertTrue(opening, opening.contains(DeskBackground.MEMORY_HEADING))
        assertTrue(opening.contains("- 用户不吃辣"))
    }

    // 前台得知道用户有哪些小应用(E3):不然「午饭花了 32 块」只会反问记到哪,「关于账本：…」也认不出来
    @Test fun miniAppsComeAfterMemoryUnderTheirOwnHeading() = runBlocking {
        val said = mutableListOf<String>()
        val withApps = deskBackground({ emptyList() }, { "- 用户不吃辣" }) { q -> said += q; "账本 · 记花销时用" }
        val text = withApps.render("午饭花了 32 块")!!
        assertEquals(listOf("午饭花了 32 块"), said)
        val heading = text.indexOf(DeskBackground.miniAppsHeading())
        assertTrue(text, heading > text.indexOf(DeskBackground.MEMORY_HEADING))
        assertTrue(text, text.endsWith("${DeskBackground.miniAppsHeading()}\n账本 · 记花销时用"))
    }

    // 数据来源只有用户能在小应用页里打开(真机 27e:前台派子任务去开,子任务折腾十步后叫用户去系统设置):小应用那一段要写明、并说去哪点
    @Test fun miniAppsSectionSaysOnlyTheUserSwitchesDataSourcesOnAndWhere() {
        val heading = DeskBackground.miniAppsHeading()
        assertTrue(heading, "only be switched on by the user" in heading && "menu → Data sources" in heading && "notification access" in heading)
    }

    @Test fun noMiniAppsNoSection() = runBlocking {
        val none = deskBackground({ emptyList() }, { null }) { null }
        assertNull(none.render("你好"))
        // 原来的两参数写法照旧:没有小应用这一段
        assertNull(deskBackground({ emptyList() }) { null }.render("你好"))
    }

    @Test fun aNewConversationOpensWithoutMemory() = runBlocking {
        assertNull(background.opening(emptyList()))
        assertTrue(asked.isEmpty())
    }
}
