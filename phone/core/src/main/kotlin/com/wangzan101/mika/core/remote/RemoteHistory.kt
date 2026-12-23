package com.wangzan101.mika.core.remote

import kotlinx.serialization.json.JsonObject

/** Read-only projections of the phone's saved conversations and runs; every connected client may read them. */
interface RemoteHistory {
    fun conversations(offset: Int, limit: Int): JsonObject
    fun turns(conversation: String, offset: Int, limit: Int): JsonObject?
    fun run(conversation: String, runId: String, offset: Int, limit: Int): JsonObject?
    fun body(conversation: String, runId: String, spanId: String, offset: Int, limit: Int): JsonObject?
}
