package com.wangzan101.mika.miniapp

import android.content.Context
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 目录里的一个小应用：[bytes] 和 [sha256] 是包的大小和摘要，下载下来对不上就不收。 */
@Serializable
data class MarketApp(val name: String, val title: String, val description: String, val bytes: Long, val sha256: String)

@Serializable
private data class MarketIndex(val version: Int, val apps: List<MarketApp>)

/**
 * 小应用目录（设计稿 §12.3），照技能市场：一个公开 GitHub 仓库 main 分支下的 `miniapps/index.json` 和
 * `miniapps/<name>.mikaapp`。仓库名、条目名都按白名单核对，拼不出别的地址；不跟重定向；
 * 包先按登记的大小限量读，再核对大小和 SHA-256，对不上就抛 [IllegalArgumentException]。
 * 下载下来的包只交给导入页给人看，目录从不直接装。都是阻塞调用，在 IO 线程上调。
 */
class MiniAppMarket(private val http: OkHttpClient = client, private val base: HttpUrl = RAW) {
    companion object {
        /** 包的上限和读包时一样。 */
        const val MAX_PACKAGE_BYTES = MiniAppPackage.MAX_BYTES
        private const val MAX_INDEX_BYTES = 128L * 1024
        private const val MAX_APPS = 100
        private val RAW = "https://raw.githubusercontent.com/".toHttpUrl()
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS).build()
        private val repoPattern = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}")
        private val namePattern = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        private val hash = Regex("[0-9a-f]{64}")
        private val json = Json { ignoreUnknownKeys = true }

        /** `owner/repository`；`.`、`..` 这样的仓库名也不收。 */
        fun validRepo(value: String) = repoPattern.matches(value) && value.substringAfter('/').trim('.').isNotEmpty()

        fun validName(value: String) = value.length <= 64 && namePattern.matches(value)

        private const val PREFS = "miniapp_market"
        private const val KEY_REPO = "repo"

        /** 设置里填的目录仓库，默认空（没有官方目录）。 */
        fun repo(context: Context): String =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_REPO, "").orEmpty()

        fun setRepo(context: Context, repo: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_REPO, repo.trim()).apply()
        }
    }

    /** 读目录索引；格式、条数、名字、大小、摘要哪一处不对都抛 [IllegalArgumentException]。 */
    fun list(repo: String): List<MarketApp> {
        require(validRepo(repo)) { "bad repository" }
        val bytes = fetch(repo, "miniapps/index.json", MAX_INDEX_BYTES)
        val doc = json.decodeFromString<MarketIndex>(bytes.decodeToString(throwOnInvalidSequence = true))
        require(doc.version == 1 && doc.apps.size <= MAX_APPS && doc.apps.distinctBy { it.name }.size == doc.apps.size) { "bad index" }
        require(doc.apps.all { a ->
            validName(a.name) && a.title.isNotBlank() && a.title.length <= 80 && a.description.length <= 300 &&
                a.bytes in 1..MAX_PACKAGE_BYTES && hash.matches(a.sha256)
        }) { "bad index entry" }
        return doc.apps
    }

    /** 下载 [app] 的包：最多读登记的大小，大小和摘要都要对上。 */
    fun download(repo: String, app: MarketApp): ByteArray {
        require(validRepo(repo)) { "bad repository" }
        require(validName(app.name) && app.bytes in 1..MAX_PACKAGE_BYTES && hash.matches(app.sha256)) { "bad entry" }
        val bytes = fetch(repo, "miniapps/${app.name}.mikaapp", app.bytes)
        require(bytes.size.toLong() == app.bytes) { "size does not match the directory" }
        require(sha256(bytes) == app.sha256) { "checksum does not match the directory" }
        return bytes
    }

    /** 读 [path]，超过 [limit] 字节抛 [IllegalArgumentException]。 */
    private fun fetch(repo: String, path: String, limit: Long): ByteArray {
        val (owner, name) = repo.split('/')
        val url = base.newBuilder().addPathSegment(owner).addPathSegment(name).addPathSegment("main")
            .addPathSegments(path).build()
        val request = Request.Builder().url(url).build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Empty response")
            require(!source.request(limit + 1)) { "larger than $limit bytes" }
            source.readByteArray()
        }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
