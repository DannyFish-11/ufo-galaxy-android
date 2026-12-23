package com.wangzan101.mika.core.cap.phonedata

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** 改系统设置时,工具说明里写的命名空间(type)要能交到 App 侧。 */
class PhoneDataWriteTest {
    private val written = mutableListOf<Pair<String, JsonObject>>()
    private val port = object : PhoneDataPort {
        override suspend fun read(kind: String, args: JsonObject) = error("no reads")
        override suspend fun write(kind: String, args: JsonObject): JsonObject {
            written += kind to args
            return buildJsonObject { put("ok", true) }
        }
        override suspend fun sendSms(to: String, text: String, sim: String?) = error("no sms")
    }
    private val secureSetting = buildJsonObject {
        put("kind", "system_setting"); put("type", "secure"); put("target", "screensaver_enabled"); put("value", "0")
    }

    @Test fun settingNamespaceIsAnAcceptedArgument() {
        assertEquals("secure", Args(PhoneDataWrite.def, secureSetting).str("type"))
    }

    @Test fun settingNamespaceReachesThePort() = runTest {
        val r = toolDispatcher(FakeScreen(), phoneData = port)
            .execute(Part.ToolCall("c1", "phone_data_write", secureSetting.toString())).content
        assertEquals(listOf("system_setting" to secureSetting), written)
        assertEquals(JsonPrimitive(true), r["ok"])
    }
}
