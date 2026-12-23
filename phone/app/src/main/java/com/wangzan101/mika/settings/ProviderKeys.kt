package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.KeyLedger
import com.wangzan101.mika.core.model.KeyPoolManager
import kotlinx.coroutines.flow.StateFlow

// 服务商存储:API Key 的增删、轮换与额度连接
/** 服务商的所有配置密钥 (KeyPool)。 */
fun ProviderStore.providerKeys(providerId: String): List<String> {
    val raw = providerKey(providerId) ?: return emptyList()
    return KeyPoolManager.shared.parseKeys(raw)
}

/** 向服务商密钥池中追加新密钥。 */
fun ProviderStore.addProviderKey(providerId: String, newKey: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val added = KeyPoolManager.shared.parseKeys(newKey)
        val combined = (current + added).distinct()
        setKey(providerId, combined.joinToString(", "))
    }
}

/** 从服务商密钥池中移除指定密钥。 */
fun ProviderStore.removeProviderKey(providerId: String, keyToRemove: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val remaining = current.filterNot { it == keyToRemove }
        setKey(providerId, remaining.joinToString(", "))
    }
}

/** 服务商当前活跃可用的密钥 (优先从 KeyPool 中自动轮询、避开限流密钥)。 */
fun ProviderStore.activeApiKey(providerId: String): String? {
    val raw = providerKey(providerId) ?: return null
    KeyPoolManager.shared.register(providerId, raw)
    return KeyPoolManager.shared.getActiveKey(providerId) ?: providerKeys(providerId).firstOrNull()
}

/**
 * 每次请求现取一把密钥交给池轮换:池里有可用密钥给池里那把,全在冷却/耗尽时落回第一把如实报错。
 * 上游拒了这把(见 [com.wangzan101.mika.core.model.keyRejectionOf])时按状态记账(429 冷却、401/403 耗尽),
 * 用成功了把它恢复成可用(落回被标过的那把也算)。没存 Key 时为 null。
 * 对话模型和不走对话的能力(图片、朗读、视频、决策、搜索接地)都经这里取密钥,免得把逗号/换行连起来的整串当成一把发出去。
 */
fun ProviderStore.keyRotation(providerId: String): ProviderKeyRotation? {
    if (providerKey(providerId) == null) return null
    return ProviderKeyRotation(
        nextKey = { activeApiKey(providerId) },
        keyLedger = KeyPoolManager.shared.ledger(providerId),
    )
}

/** 一次请求按密钥池轮换用的两样:现取下一把密钥,和每把用下来的记账(被拒冷却/耗尽,用成功了恢复可用)。 */
class ProviderKeyRotation(
    val nextKey: () -> String?,
    val keyLedger: KeyLedger,
)

/** 这个模型配置所属服务商的 Key。动态优先从 KeyPool 中返回健康的活跃密钥。 */
fun ProviderStore.apiKey(configId: String): String? =
    _configs.value.firstOrNull { it.id == configId }?.let { activeApiKey(it.providerId) }

/** 服务商的 Key 原文。解不开(例如密钥库被系统清掉)时当作没有 Key。 */
fun ProviderStore.providerKey(providerId: String): String? {
    val enc = synchronized(this) { keys[providerId] } ?: return null
    return runCatching { String(cipher.decrypt(decode(enc))) }.getOrNull()
}

/** 只为仍匹配这次额度查询的服务商配置取 Key;存着多把时只取池里的一把,不能把整串当成一把发出去。 */
internal fun ProviderStore.allowanceKey(provider: Provider, revision: Long): String? = synchronized(this) {
    if (matchesAllowanceConnection(provider, revision)) providerKeys(provider.id).firstOrNull() else null }

internal fun ProviderStore.matchesAllowanceConnection(provider: Provider, revision: Long): Boolean {
    val current = provider(provider.id) ?: return false
    return current.baseUrl == provider.baseUrl && current.kind == provider.kind && current.signIn == provider.signIn &&
        (_providerKeyRevisions.value[provider.id] ?: 0L) == revision
}

/** 这个服务商存了 Key 没有(本地服务可以不填)。 */
fun ProviderStore.hasKey(providerId: String): Boolean = synchronized(this) { providerId in keys }

/**
 * 各服务商池里被上游拒绝过(401/403)、这次运行里不再参与轮换的 Key(服务商 id → 被拒绝的 Key);
 * 重新保存这家的 Key 或重新启用后不再有。见 [KeyPoolManager.rejected]。
 */
val ProviderStore.rejectedProviderKeys: StateFlow<Map<String, Set<String>>> get() = KeyPoolManager.shared.rejected

/** 让这家服务商被拒绝过的 Key 重新参与轮换。 */
fun ProviderStore.reactivateProviderKeys(providerId: String) = KeyPoolManager.shared.reactivate(providerId)

internal fun ProviderStore.setKey(providerId: String, apiKey: String) {
    keys = if (apiKey.isEmpty()) keys - providerId else keys + (providerId to encode(cipher.encrypt(apiKey.toByteArray())))
    writeAtomically(keyFile, keysJson())
    val revisions = _providerKeyRevisions.value
    _providerKeyRevisions.value = revisions + (providerId to ((revisions[providerId] ?: 0L) + 1))
    KeyPoolManager.shared.register(providerId, apiKey)
}

/** 换掉一个服务商的 Key(它下面的模型都用这一个)。 */
fun ProviderStore.updateProviderKey(providerId: String, apiKey: String) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, apiKey)
    }
}
