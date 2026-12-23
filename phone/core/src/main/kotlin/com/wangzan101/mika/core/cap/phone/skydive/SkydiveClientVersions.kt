package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.HttpSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 握手要报的 Skydive 客户端版本:内置的和上次问到的([load]),取新的那个。
 * 只在被拒时才去问([fetch]):依次试 [urls](同一个文件的官方地址和镜像),问不到就照现在的来。
 */
class SkydiveClientVersions(
    private val http: OkHttpClient,
    private val urls: () -> List<String>,
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    val current: String
        get() = load()?.takeIf { SkydiveProtocol.isNewer(it, SkydiveProtocol.CLIENT_VERSION) } ?: SkydiveProtocol.CLIENT_VERSION

    /** 问一次;比现在用的新就记下并返回,否则为 null。 */
    suspend fun fetch(): String? {
        val found = withTimeoutOrNull(TOTAL_MS) { urls().firstNotNullOfOrNull { ask(it) } } ?: return null
        if (!SkydiveProtocol.isNewer(found, current)) return null
        save(found)
        return found
    }

    private suspend fun ask(url: String): String? = try {
        withTimeoutOrNull(EACH_MS) { HttpSupport.execute(http, Request.Builder().url(url).build()) }
            ?.takeIf { it.status == 200 }?.let { SkydiveProtocol.parseClientVersion(it.body) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TOTAL_MS = 8_000L
        const val EACH_MS = 2_500L
    }
}
