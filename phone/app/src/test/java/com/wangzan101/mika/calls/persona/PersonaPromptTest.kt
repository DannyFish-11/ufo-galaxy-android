package com.wangzan101.mika.calls.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaPromptTest {
    private val cfg = CallPersonaConfig(enabled = true, ownerName = "李女士",
        owner = listOf(OwnerItem("手机", "13800000000", true), OwnerItem("常用地址", "某路 1 号", false), OwnerItem("车牌", "", true)))

    @Test
    fun blockCarriesPersonaRulesAndOnlyTheDetailsThatAreOn() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = true)
        assertTrue("李女士的 AI 秘书" in block)
        assertFalse(PersonaDefaults.OWNER in block)
        assertTrue("- 手机：13800000000" in block)
        assertFalse("某路" in block)
        assertFalse("车牌" in block)
        assertTrue(PersonaPrompt.FOCUS_RULE in block)
    }

    @Test
    fun focusRuleStaysOutOfRealtimeCalls() {
        assertFalse(PersonaPrompt.FOCUS_RULE in PersonaPrompt.systemBlock(cfg, standard = false, outgoing = true))
    }

    @Test
    fun unnamedOwnerIsCalledTheOwnerInThePromptButNotOutLoud() {
        val unnamed = cfg.copy(ownerName = "")
        assertTrue("机主的 AI 秘书" in PersonaPrompt.systemBlock(unnamed, standard = true, outgoing = true))
        assertNull(PersonaPrompt.spoken("我是${PersonaDefaults.OWNER}的 AI 秘书", unnamed))
        assertEquals("嗯，好的。", PersonaPrompt.spoken("嗯，好的。", unnamed))
        assertNull(PersonaPrompt.spoken("  ", cfg))
    }

    @Test
    fun incomingCallsGetThePersonaButNotTheOwnerDetails() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = false)
        assertTrue("李女士的 AI 秘书" in block)
        assertFalse("13800000000" in block)
        assertFalse("机主资料" in block)
    }

    @Test
    fun emptyProfileSaysSo() {
        assertEquals("（没有）", PersonaPrompt.profile(cfg.copy(owner = emptyList())))
    }

    @Test
    fun defaultsNameNoRealPeopleOrPlaces() {
        val text = PersonaDefaults.cards.joinToString { "${it.who}${it.examples}${it.whoami}" }
        listOf("王", "外婆家", "138").forEach { assertFalse(it, it in text) }
    }
}
