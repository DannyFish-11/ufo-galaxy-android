package com.wangzan101.mika.crossdevice

import com.ufo.galaxy.config.PairingTokenKeeper
import com.ufo.galaxy.shared.protocol.CleartextPolicy
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.Base64

/** 配对时去哪儿找那台电脑。 */
object CenterAddress {
    const val DEFAULT_PORT = 9000

    /** 依次去试的地址:粘的是链接时,链接里就带着电脑的每条路;再加上人填的那个。公网上的只认加密的。 */
    fun candidates(codeOrLink: String, typed: String): List<String> =
        (fromLink(codeOrLink) + listOfNotNull(normalize(typed))).distinct().filter(CleartextPolicy::isPermitted)

    /** `192.168.1.5`、`192.168.1.5:9000`、`https://pc.example` 都认;认不出来是 null。 */
    fun normalize(typed: String): String? {
        val text = typed.trim().trimEnd('/')
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val base = PairingTokenKeeper.httpBase(if ("://" in text) text else "http://$text") ?: return null
        return if ("://" in text || base.substringAfter("://").contains(':')) base else "$base:$DEFAULT_PORT"
    }

    private fun fromLink(link: String): List<String> = runCatching {
        val payload = link.trim().takeIf { it.startsWith("galaxy://") }?.substringAfter("c=")?.substringBefore('&') ?: return emptyList()
        val card = Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(payload.replace("%3D", "").trimEnd('=')))).jsonObject
        (card["candidates"] as JsonArray).mapNotNull { PairingTokenKeeper.httpBase((it as JsonObject).str("url")) }
    }.getOrDefault(emptyList())
}

/** 此刻的状态说成一句,按钮、设置页共用。 */
fun CrossDeviceState.label(): String = when (this) {
    CrossDeviceState.NotPaired -> tr(R.string.cross_device_state_unpaired)
    CrossDeviceState.Off -> tr(R.string.state_off)
    CrossDeviceState.Connecting -> tr(R.string.cross_device_state_connecting)
    is CrossDeviceState.Connected -> tr(R.string.cross_device_state_connected, when (path) {
        "lan" -> tr(R.string.cross_device_path_lan)
        "tailscale" -> tr(R.string.cross_device_path_private)
        else -> tr(R.string.cross_device_path_internet)
    })
    is CrossDeviceState.Retrying -> tr(R.string.cross_device_state_retrying)
    CrossDeviceState.NeedsPairing -> tr(R.string.cross_device_state_repair)
}
