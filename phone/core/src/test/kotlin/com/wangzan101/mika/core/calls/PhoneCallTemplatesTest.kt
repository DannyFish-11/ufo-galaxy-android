package com.wangzan101.mika.core.calls

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCallTemplatesTest {
    @Test fun sceneIsParsedOnlyFromKnownIds() {
        val task = parsePhoneCallTask(buildJsonObject { put("goal", "订周五晚上的位子"); put("scene", "restaurant") })
        assertEquals(PhoneCallScene.Restaurant, task?.scene)
        assertNull(parsePhoneCallTask(buildJsonObject { put("goal", "查营业时间") })?.scene)
    }

    @Test fun noTemplatesMeansNoPromptSection() {
        assertNull(PhoneCallsCapability.templatesSection(emptyList()))
        assertNull(PhoneCallsCapability.templatesSection(listOf(PhoneCallTemplate(" ", "任务"), PhoneCallTemplate("空任务", " "))))
    }

    @Test fun templatesListSceneAndOnlyTheirOwnSavedNumber() {
        val section = PhoneCallsCapability.templatesSection(listOf(
            PhoneCallTemplate("Book a table", "Book a table for two\nby the window", PhoneCallScene.Restaurant, "13800000000", "Bistro"),
            PhoneCallTemplate("Ask the landlord", "Ask when the heating will be fixed"),
        ))!!
        assertTrue(section.contains("- Book a table [scene: restaurant] (number: 13800000000, contact: Bistro): Book a table for two by the window"))
        assertTrue(section.contains("- Ask the landlord: Ask when the heating will be fixed"))
        assertFalse(section.contains("Ask the landlord [scene"))
    }
}
