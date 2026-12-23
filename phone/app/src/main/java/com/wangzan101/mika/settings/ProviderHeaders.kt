package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ProviderHeaderPolicy
import com.wangzan101.mika.core.model.ProviderRequestHeaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64
import java.util.UUID

data class ProviderHttpHeader(
    val name: String,
    val value: String,
    val enabled: Boolean = true,
    val id: String = UUID.randomUUID().toString(),
) {
    override fun toString(): String = "ProviderHttpHeader(name=$name, enabled=$enabled, value=redacted)"
}

object ProviderHttpHeaders {
    fun normalize(headers: List<ProviderHttpHeader>): List<ProviderHttpHeader> = headers.map {
        it.copy(name = it.name.trim(' ', '\t'))
    }

    enum class Problem { Name, Duplicate, Value }

    fun problem(headers: List<ProviderHttpHeader>, header: ProviderHttpHeader): Problem? = when {
        !ProviderHeaderPolicy.isNameLegal(header.name) -> Problem.Name
        headers.count { it.name.equals(header.name, ignoreCase = true) } > 1 -> Problem.Duplicate
        header.value.isBlank() || !ProviderHeaderPolicy.isValueLegal(header.value) -> Problem.Value
        else -> null
    }

    fun validate(headers: List<ProviderHttpHeader>): Boolean = headers.all { problem(headers, it) == null }

    fun templates(headers: List<ProviderHttpHeader>, allowApiKey: Boolean = true): Map<String, String> = headers.filter {
        it.enabled && (allowApiKey || !it.value.contains(ProviderRequestHeaders.API_KEY))
    }.associate { it.name to it.value }

    internal fun encode(headers: List<ProviderHttpHeader>): String = buildJsonArray {
        headers.forEach { header ->
            addJsonObject {
                put("id", header.id)
                put("name", header.name)
                put("value", header.value)
                if (!header.enabled) put("enabled", false)
            }
        }
    }.toString()

    internal fun decode(raw: String): List<ProviderHttpHeader> = runCatching {
        Json.parseToJsonElement(raw).jsonArray.mapIndexedNotNull { index, item ->
            val obj = item.jsonObject
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: "legacy-$index"
            val name = (obj["name"] as? JsonPrimitive)?.content ?: return@mapIndexedNotNull null
            val value = (obj["value"] as? JsonPrimitive)?.content ?: return@mapIndexedNotNull null
            ProviderHttpHeader(name, value, (obj["enabled"] as? JsonPrimitive)?.content?.toBoolean() ?: true, id)
        }.filter { ProviderHeaderPolicy.isLegal(it.name, it.value) }
    }.getOrDefault(emptyList())
}

internal class ProviderHeaderSecrets(
    private val file: File,
    private val cipher: KeyCipher,
) {
    private var values: Map<String, String> = emptyMap()

    fun load() {
        values = if (!file.isFile) emptyMap() else runCatching {
            Json.parseToJsonElement(file.readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }.getOrDefault(emptyMap())
    }

    fun token(providerId: String): String = synchronized(this) { values[providerId].orEmpty() }

    fun get(providerId: String): List<ProviderHttpHeader> = synchronized(this) {
        val encoded = values[providerId] ?: return emptyList()
        runCatching { ProviderHttpHeaders.decode(String(cipher.decrypt(Base64.getDecoder().decode(encoded)), Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    fun set(providerId: String, headers: List<ProviderHttpHeader>, write: (String) -> Unit) {
        val normalized = ProviderHttpHeaders.normalize(headers)
        require(ProviderHttpHeaders.validate(normalized))
        val encrypted = if (normalized.isEmpty()) null else Base64.getEncoder().encodeToString(
            cipher.encrypt(ProviderHttpHeaders.encode(normalized).toByteArray(Charsets.UTF_8)),
        )
        synchronized(this) {
            if (encrypted == null && providerId !in values) return
            val next = if (encrypted == null) values - providerId else values + (providerId to encrypted)
            val json = buildJsonObject { next.forEach { (id, value) -> put(id, value) } }.toString()
            write(json)
            values = next
        }
    }

    fun remove(providerId: String, write: (String) -> Unit) = set(providerId, emptyList(), write)
}

fun ProviderStore.providerHeaders(providerId: String): List<ProviderHttpHeader> = headerSecrets.get(providerId)

fun ProviderStore.setProviderHeaders(providerId: String, headers: List<ProviderHttpHeader>) {
    synchronized(this) {
        requireNotNull(provider(providerId))
        headerSecrets.set(providerId, headers) { text -> writeAtomically(headerFile, text) }
        health.clearProvider(providerId)
    }
}

internal fun ProviderStore.clearProviderHeaders(providerId: String) {
    headerSecrets.remove(providerId) { text -> writeAtomically(headerFile, text) }
}
