package com.wangzan101.mika.voice.model

import com.wangzan101.mika.calls.VolcRealtimeException
import com.wangzan101.mika.core.model.ModelError
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceModelErrorTest {
    @Test
    fun `model not found is unsupported while auth remains auth failed`() {
        assertEquals(VoiceErrorCategory.UNSUPPORTED, VoiceModelError.from(ModelError.ModelNotFound("gemini-2.5-flash")).category)
        assertEquals(VoiceErrorCategory.AUTH_FAILED, VoiceModelError.from(ModelError.Auth()).category)
    }

    @Test
    fun `model unavailable realtime failure stays unsupported`() {
        assertEquals(
            VoiceErrorCategory.UNSUPPORTED,
            VoiceModelError.from(VolcRealtimeException(VolcRealtimeException.Kind.MODEL_UNAVAILABLE)).category,
        )
    }
}
