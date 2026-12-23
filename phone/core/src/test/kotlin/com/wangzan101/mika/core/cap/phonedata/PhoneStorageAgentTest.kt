package com.wangzan101.mika.core.cap.phonedata

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.testing.fakeModel
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneStorageAgentTest {
    @Test fun naturalLanguageQuestionReadsAndReportsLargestInstalledApp() = runTest {
        val port = object : PhoneDataPort {
            override suspend fun read(kind: String, args: JsonObject): JsonObject {
                assertEquals("app_storage", kind)
                return buildJsonObject {
                    put("ok", true)
                    put("apps", Json.parseToJsonElement("""
                        [
                          {"package":"com.example.large","app":"Large App","total_bytes":9000},
                          {"package":"com.example.small","app":"Small App","total_bytes":1200}
                        ]
                    """))
                }
            }

            override suspend fun write(kind: String, args: JsonObject): JsonObject = error("read-only test")
            override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject = error("read-only test")
        }
        val model = fakeModel {
            call("phone_data_read", "kind" to "app_storage", "limit" to 50)
            replyTo { request ->
                val result = request.messages.asSequence()
                    .flatMap { it.parts.asSequence() }
                    .filterIsInstance<Part.ToolResult>()
                    .last()
                val first = Json.parseToJsonElement(result.content).jsonObject["apps"]!!.jsonArray.first().jsonObject
                text("${first["app"]!!.jsonPrimitive.content} uses the most storage.")
            }
        }

        val end = AgentLoop(model, toolDispatcher(FakeScreen(), phoneData = port), "BASE")
            .run("Which installed app uses the most storage?")

        assertTrue("Expected successful answer, got $end", end is TaskState.Succeeded)
        assertEquals("Large App uses the most storage.", (end as TaskState.Succeeded).answer)
        assertEquals(0, model.remaining)
        assertTrue(model.requests.first().tools.any { it.name == "phone_data_read" })
    }
}
