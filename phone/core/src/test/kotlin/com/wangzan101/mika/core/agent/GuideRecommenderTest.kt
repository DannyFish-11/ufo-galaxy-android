package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.learn.knowledge.GuideInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideRecommenderTest {
    /** 索引里每份技能的说明先截到 199 个单元:切点落在 emoji 中间时退一格,不以半个代理结尾。 */
    @Test fun anIndexedDescriptionIsNotCutInsideAnEmoji() {
        val long = GuideInfo("skill", "s", "S", "d".repeat(198) + "🎉还有", emptyList(), emptyList(), emptyList())
        assertEquals("- skill:s(S):" + "d".repeat(198) + "…", GuideRecommender.skillLines(listOf(long), budget = 10_000))
    }
}
