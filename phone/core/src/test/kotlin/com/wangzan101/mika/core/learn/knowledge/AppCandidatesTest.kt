package com.wangzan101.mika.core.learn.knowledge

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCandidatesTest {
    private val phone = listOf(
        "com.hihonor.calculator" to "计算器",
        "com.hihonor.notepad" to "笔记",
        "com.hihonor.deskclock" to "时钟",
        "com.android.settings" to "设置",
        "com.tencent.mm" to "微信",
        "com.tencent.weread" to "微信读书",
        "com.xingin.xhs" to "小红书",
        "com.hihonor.camera" to "相机",
        "com.gorgeous.lite" to "轻颜",
        "com.tencent.zebra" to "天天P图",
        "com.example.longcat" to "长猫记账",
    )

    /** 系统登记的各类默认 App(像手机上那样:相机一类有好几个)。 */
    private val system = AppKindLookup { kind ->
        when (kind) {
            AppKind.CALCULATOR -> listOf("com.hihonor.calculator")
            AppKind.CLOCK -> listOf("com.hihonor.deskclock")
            AppKind.CAMERA -> listOf("com.hihonor.camera", "com.gorgeous.lite", "com.tencent.zebra")
            AppKind.NOTES -> emptyList() // 这台没登记笔记角色
            else -> emptyList()
        }
    }

    private suspend fun pkgs(text: String, lookup: AppKindLookup? = system, covered: Set<String> = emptySet(), others: List<String> = emptyList()) =
        AppCandidates.resolve(text, phone, lookup, covered, others).map { it.pkg }

    @Test fun kindResolvedBySystem() = runTest {
        assertEquals(listOf("com.hihonor.calculator"), pkgs("用手机自带的计算器算 98765 除以 25"))
    }

    /** 说「备忘录」,手机上叫「笔记」,系统也没登记:按显示名属于这一类找到。 */
    @Test fun kindWordDiffersFromLabel() = runTest {
        assertEquals(listOf("com.hihonor.notepad"), pkgs("在手机自带的备忘录里新建一条笔记"))
        assertEquals(listOf("com.hihonor.notepad"), pkgs("新建一条笔记"))
    }

    /** 「设置一个闹钟」不是要开设置;过于泛的显示名不按名字算。 */
    @Test fun genericLabelIsNotAName() = runTest {
        assertEquals(listOf("com.hihonor.deskclock"), pkgs("帮我设置一个明早七点的闹钟"))
        assertEquals(listOf("com.hihonor.deskclock"), pkgs("设置闹钟"))
    }

    @Test fun longerNameWins() = runTest {
        assertEquals(listOf("com.tencent.weread"), pkgs("打开微信读书看看书架"))
        assertEquals(listOf("com.tencent.mm"), pkgs("给妈妈发微信"))
    }

    /** 「小红书笔记」说的是小红书里的东西,不是笔记 App。 */
    @Test fun wordRightAfterAnotherAppNameBelongsToIt() = runTest {
        assertEquals(listOf("com.xingin.xhs"), pkgs("发一条小红书笔记"))
        // 别处认得的名字(知识条目)也算:没装也不把后面的说法当成种类
        assertEquals(emptyList<String>(), pkgs("看看豆瓣笔记", others = listOf("豆瓣")))
        // 中间夹「里的」也是那个 App 里的东西
        assertEquals(listOf("com.xingin.xhs"), pkgs("打开小红书里的笔记看看"))
        // 中间夹的是别的字,种类说法照算
        assertEquals(listOf("com.tencent.mm", "com.hihonor.calculator"), pkgs("打开微信和计算器"))
    }

    /** 两个 App 名字挨着说,各算各的。 */
    @Test fun adjacentAppNamesBothCount() = runTest {
        assertEquals(listOf("com.xingin.xhs", "com.tencent.mm"), pkgs("小红书微信都看一下"))
    }

    /** 一类有好几个(相机)全列出,交给模型挑;多于上限就不给。 */
    @Test fun severalOfAKindAreAllListedUpToTheLimit() = runTest {
        assertEquals(listOf("com.hihonor.camera", "com.gorgeous.lite", "com.tencent.zebra"), pkgs("用相机拍张照"))
        val crowded = AppKindLookup { if (it == AppKind.CAMERA) phone.map { p -> p.first } else emptyList() }
        assertEquals(emptyList<String>(), pkgs("用相机拍张照", crowded))
    }

    @Test fun thirdPartyLabelNotInKnowledge() = runTest {
        assertEquals(listOf("com.example.longcat"), pkgs("在长猫记账里记一笔午饭 30 元"))
    }

    @Test fun alreadyCoveredOrNothingMatchedGivesNothing() = runTest {
        assertEquals(emptyList<String>(), pkgs("打开小红书", covered = setOf("com.xingin.xhs")))
        assertEquals(emptyList<String>(), pkgs("今天天气怎么样"))
        assertNull(AppCandidates.line(emptyList()))
    }

    /** 系统查不了(没接、或出错)时只按显示名找,不报错。 */
    @Test fun lookupFailureFallsBackToLabels() = runTest {
        val broken = AppKindLookup { error("no") }
        assertEquals(listOf("com.hihonor.calculator"), pkgs("用计算器算一下", broken))
        assertEquals(listOf("com.hihonor.calculator"), pkgs("用计算器算一下", null))
    }

    @Test fun englishNeedsWordBoundary() = runTest {
        val en = listOf("com.example.notes" to "Notes", "com.example.calc" to "Calculator")
        assertEquals(listOf("com.example.calc"), AppCandidates.resolve("open the calculator", en, null).map { it.pkg })
        assertEquals(emptyList<String>(), AppCandidates.resolve("check the denotes field", en, null).map { it.pkg })
    }

    @Test fun lineNamesLabelPackageAndKind() = runTest {
        val line = AppCandidates.line(AppCandidates.resolve("用计算器算一下", phone, system))!!
        assertTrue(line, line.endsWith("计算器 (com.hihonor.calculator, calculator)"))
    }
}
