package com.wangzan101.mika.calls.ui

import com.wangzan101.mika.calls.templates.CallTemplate
import com.wangzan101.mika.core.calls.PhoneCallScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallTaskDraftTemplateTest {
    private val booking = CallTemplate("t1", "订位", "订周五晚上两位", PhoneCallScene.Restaurant.id, "13800000000", "楼下小馆")

    @Test fun usingATemplateFillsTheTaskSceneAndAnEmptyNumber() {
        val draft = CallTaskDraft()
        draft.questions = "旧问题"
        assertTrue(draft.wouldReplaceTask(booking))
        draft.useTemplate(booking)
        assertEquals("订周五晚上两位", draft.goal)
        assertEquals("", draft.questions)
        assertEquals(PhoneCallScene.Restaurant, draft.sceneKind)
        assertEquals("13800000000", draft.number)
        assertEquals("楼下小馆", draft.contactName)
        // 号码改成别的,联系人名不再跟着显示
        draft.number = "13900000000"
        assertEquals("", draft.contactName)
    }

    @Test fun aDifferentNumberIsOnlyReplacedWhenAsked() {
        val draft = CallTaskDraft()
        draft.number = "13900000000"
        assertTrue(draft.templateNumberConflict(booking))
        draft.useTemplate(booking, withNumber = false)
        assertEquals("13900000000", draft.number)
        draft.number = "138 0000 0000"
        assertFalse(draft.templateNumberConflict(booking))
    }

    @Test fun sceneSurvivesSavedStateAndClearUndo() {
        val draft = CallTaskDraft().apply { useTemplate(booking) }
        val restored = with(CallTaskDraft.Saver) { restore(androidx.compose.runtime.saveable.SaverScope { true }.save(draft)!!) }!!
        assertEquals(draft.snapshotFields(), restored.snapshotFields())
        assertEquals("楼下小馆", restored.contactName)
        val cleared = draft.clearText()!!
        assertEquals("", draft.scene)
        assertTrue(draft.undoClear(cleared))
        assertEquals(PhoneCallScene.Restaurant, draft.sceneKind)
        assertEquals("楼下小馆", draft.contactName)
    }
}
