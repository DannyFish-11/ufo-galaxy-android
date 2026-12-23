package com.wangzan101.mika.mcp.ui

import com.wangzan101.mika.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpReplaceCredentialTest {
    @Test
    fun singleFieldDialogsUseReplaceHintInsteadOfLeaveBlankHint() {
        assertEquals(R.string.mcp_manage_replace_single_hint, mcpReplaceCredentialHintRes(0))
        assertEquals(R.string.mcp_manage_replace_single_hint, mcpReplaceCredentialHintRes(1))
    }

    @Test
    fun multiFieldPresetDialogKeepsLeaveBlankHint() {
        assertEquals(R.string.mcp_manage_replace_hint, mcpReplaceCredentialHintRes(2))
        assertEquals(R.string.mcp_manage_replace_hint, mcpReplaceCredentialHintRes(3))
    }

    @Test
    fun customTokenRequiresNonBlankInputToSave() {
        assertFalse(mcpReplaceCredentialCanSave(0, emptyMap(), ""))
        assertFalse(mcpReplaceCredentialCanSave(0, emptyMap(), "   "))
        assertTrue(mcpReplaceCredentialCanSave(0, emptyMap(), "new-tok"))
    }

    @Test
    fun presetSecretsAllowPartialUpdateWhenAnyFieldIsNonBlank() {
        assertFalse(mcpReplaceCredentialCanSave(1, mapOf("api_key" to ""), ""))
        assertTrue(mcpReplaceCredentialCanSave(1, mapOf("api_key" to "new-key"), ""))
        assertFalse(mcpReplaceCredentialCanSave(2, mapOf("api_key" to "", "api_secret" to "  "), ""))
        assertTrue(mcpReplaceCredentialCanSave(2, mapOf("api_key" to "new-key", "api_secret" to ""), ""))
        assertTrue(mcpReplaceCredentialCanSave(2, mapOf("api_key" to "new-key", "api_secret" to "new-sec"), ""))
    }
}
