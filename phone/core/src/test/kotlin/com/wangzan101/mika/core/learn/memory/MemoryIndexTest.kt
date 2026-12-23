package com.wangzan101.mika.core.learn.memory

import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryIndexTest {
    @Test fun tokenizeBigramsSingleHanAndWords() {
        assertEquals(listOf("不要", "要香", "香菜"), Tokenize.terms("不要香菜"))
        assertEquals(listOf("香"), Tokenize.terms("香"))
        assertEquals(listOf("用", "didi", "打车", "100"), Tokenize.terms("用 DiDi 打车,100"))
        assertEquals(listOf("香菜", "香", "菜", "辣"), Tokenize.terms("香菜 辣", withUnigrams = true))
    }

    @Test fun singleSharedTermHitsWithOneItemAndWith499Distractors() {
        val target = mem("外卖不要香菜", keywords = listOf("外卖"))
        assertEquals(target, MemoryIndex(listOf(target)).search("点外卖", 8).single().first)
        val big = MemoryIndex(distractors(499) + target).search("点外卖", 8)
        assertEquals(target, big.single().first)
        assertTrue(big.single().second >= MemoryContext.MIN_SCORE)
    }

    @Test fun singleRareTermWithoutKeywordNoHit() {
        // 只此一条有「以后」,但它不是检索词:不算相关
        val index = MemoryIndex(distractors(20) + mem("用户以后都用支付宝付款", keywords = listOf("支付宝", "付款")))
        assertTrue(index.search("以后再说吧", 8).isEmpty())
        assertTrue(MemoryIndex(listOf(mem("外卖不要香菜"))).search("点外卖", 8).isEmpty())
    }

    @Test fun stopTermOnlyNoHit() {
        val index = MemoryIndex(distractors(499) + mem("外卖不要香菜"))
        assertTrue(index.search("不要放葱", 8).isEmpty())
    }

    @Test fun commonSingleTermNotRelevant() {
        val many = (1..60).map { mem("外卖第${it}单送到了") }
        assertTrue(MemoryIndex(many).search("外卖", 8).isEmpty())
    }

    @Test fun singleCharKeywordMatches() {
        val target = mem("订餐口味清淡", keywords = listOf("辣"))
        assertEquals(target, MemoryIndex(distractors(10) + target).search("不要辣的", 8).single().first)
    }

    @Test fun chineseBigramMatches() {
        val target = mem("不要香菜", keywords = listOf("香菜"))
        val hits = MemoryIndex(distractors(10) + target).search("外卖香菜", limit = 3)
        assertEquals(target, hits.first().first)
        assertEquals(1, hits.size)
    }

    @Test fun keywordsBridgeSynonyms() {
        val target = mem("订餐不要辣", keywords = listOf("外卖", "口味"))
        val hits = MemoryIndex(distractors(10) + target).search("点外卖", limit = 3)
        assertEquals(target, hits.single().first)
    }

    @Test fun pendingExcludedByDefault() {
        val pending = mem("点外卖先比价", kind = MemoryKind.procedure, status = MemoryStatus.pending, keywords = listOf("外卖"))
        val index = MemoryIndex(distractors(5) + pending)
        assertTrue(index.search("外卖", limit = 8).isEmpty())
        assertEquals(pending, index.search("外卖", limit = 8, includePending = true).single().first)
    }

    @Test fun englishCaseInsensitive() {
        val target = mem("Use DiDi for rides", keywords = listOf("didi"))
        val hits = MemoryIndex(distractors(5) + target).search("didi", limit = 8)
        assertEquals(target, hits.single().first)
    }

    @Test fun tokenizeNonLatinWords() {
        assertEquals(listOf("не", "добавляй", "кинзу", "в", "суп"), Tokenize.terms("Не добавляй кинзу в суп"))
        // 越南语 NFD 写法:组合附加符号要留在词里,不能被当成词边界
        val nfd = Normalizer.normalize("rau mùi", Normalizer.Form.NFD)
        assertEquals(listOf("rau", nfd.substringAfter(' ')), Tokenize.terms(nfd))
        // 汉字仍走两字切分,不会被并进相邻的拉丁词
        assertEquals(listOf("用", "didi", "打车"), Tokenize.terms("用DiDi打车"))
    }

    @Test fun russianQueryMatches() {
        val target = mem("Не добавляй кинзу в суп", keywords = listOf("кинза"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("кинзу в суп", limit = 8).single().first)
        assertTrue(index.search("москва погода", limit = 8).isEmpty())
    }

    @Test fun arabicQueryMatches() {
        val target = mem("لا تضف الكزبرة إلى الشوربة", keywords = listOf("كزبرة"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("الكزبرة الشوربة", limit = 8).single().first)
        assertTrue(index.search("الطقس في القاهرة", limit = 8).isEmpty())
    }

    @Test fun koreanQueryMatches() {
        val target = mem("김치찌개에 고수를 넣지 마", keywords = listOf("고수"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("고수를 넣지", limit = 8).single().first)
        assertTrue(index.search("서울 날씨", limit = 8).isEmpty())
    }

    @Test fun vietnameseDiacriticsQueryMatches() {
        val target = mem("Đừng cho rau mùi vào phở", keywords = listOf("rau mùi"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("rau mùi", limit = 8).single().first)
        assertTrue(index.search("thời tiết hôm nay", limit = 8).isEmpty())
    }

    @Test fun rankedByScoreAndLimited() {
        val strong = mem("外卖不要香菜不要葱")
        val weak = mem("外卖常点面条")
        val hits = MemoryIndex(distractors(10) + weak + strong).search("外卖不要香菜", limit = 1)
        assertEquals(listOf(strong), hits.map { it.first })
    }

    // 用户主动查找:同一个词在好几条里都有,也要都能列出来(相关性召回只认独占的词,设置页搜索不能这样)
    @Test fun lookupFindsEveryItemContainingTheSharedWord() {
        val home = mem("用户住在上海")
        val food = mem("用户喜欢上海菜")
        val index = MemoryIndex(listOf(home, food))
        assertTrue(index.search("上海", 8).isEmpty())
        assertEquals(setOf(home, food), index.lookup("上海", 8).map { it.first }.toSet())
    }

    @Test fun lookupMatchesKeywordsAndKeepsPendingOutByDefault() {
        val keyworded = mem("用户喜欢本帮菜", keywords = listOf("上海"))
        val pending = mem("点上海菜先看评价", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        val index = MemoryIndex(distractors(10) + keyworded + pending)
        assertEquals(listOf(keyworded), index.lookup("上海", 8).map { it.first })
        assertEquals(setOf(keyworded, pending), index.lookup("上海", 8, includePending = true).map { it.first }.toSet())
    }

    @Test fun lookupNeedsEveryQueryWordAndKeepsCaseInsensitive() {
        val target = mem("用户住在上海,不吃香菜")
        val index = MemoryIndex(listOf(target) + distractors(10))
        assertEquals(listOf(target), index.lookup("上海 香菜", 8).map { it.first })
        assertTrue(index.lookup("上海 葱", 8).isEmpty())
        val ride = mem("Use DiDi for rides")
        assertEquals(listOf(ride), MemoryIndex(listOf(ride)).lookup("didi", 8).map { it.first })
    }
}
