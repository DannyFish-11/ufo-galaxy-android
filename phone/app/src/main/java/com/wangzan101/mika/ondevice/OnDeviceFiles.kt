package com.wangzan101.mika.ondevice

import android.os.StatFs
import com.wangzan101.mika.about.ApkIntegrity
import com.wangzan101.mika.about.DownloadPhase
import com.wangzan101.mika.download.DownloadFile
import com.wangzan101.mika.download.DownloadProgress
import com.wangzan101.mika.download.VerifiedDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * 手机自己的模型的两个文件(语言部分、看图部分)在 [dir] 里的存放、下载和删除。
 *
 * 大小和 SHA-256 在下载前向来源问:这两个文件在 HuggingFace 上按 LFS 存,HEAD 的回应里就带着。下完核对通过才写一份
 * `<文件名>.sha256`,有它才算装好——光有同名文件不算,可能是半截的。两个文件各自下载,一个失败不连累另一个重来。
 */
class OnDeviceFiles(
    private val dir: File,
    private val http: OkHttpClient,
    private val download: VerifiedDownload,
    /** 这台机器跑得了(处理器够新,APK 里带着推理程序)。 */
    val supported: Boolean,
    private val metered: () -> Boolean,
    private val scope: CoroutineScope,
    /** 删文件之前先停下正在用它们的进程。 */
    private val release: () -> Unit,
    private val sources: List<String> = SOURCES,
    private val freeBytes: () -> Long = { StatFs(dir.apply { mkdirs() }.path).availableBytes },
) {
    enum class Start { Started, NoSpace, Metered }

    val language = File(dir, LANGUAGE)
    val vision = File(dir, VISION)
    private val all = listOf(language, vision)

    private val _installed = MutableStateFlow(supported && all.all(::ready))
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    /** 两个文件合起来的进度;一个下好、另一个还在下时也算在下。 */
    val progress: Flow<DownloadProgress> = combine(all.map { download.progress(it.name) }) { parts ->
        val phase = listOf(DownloadPhase.Downloading, DownloadPhase.Failed).firstOrNull { p -> parts.any { it.phase == p } } ?: DownloadPhase.Idle
        val sizes = all.zip(parts) { f, p -> if (p.totalBytes >= 0) p.doneBytes to p.totalBytes else if (ready(f)) f.length() to f.length() else 0L to -1L }
        DownloadProgress(phase, sizes.sumOf { it.first }, if (sizes.any { it.second < 0 }) TOTAL_BYTES else sizes.sumOf { it.second },
            parts.firstNotNullOfOrNull { it.error })
    }

    /** 用户点「下载」;按流量计费的网络先返回 [Start.Metered],确认后带 [confirmed] 再来。 */
    fun start(confirmed: Boolean = false): Start {
        val missing = all.filterNot(::ready)
        if (freeBytes() < TOTAL_BYTES - all.filter(::ready).sumOf { it.length() } + SPACE_MARGIN) return Start.NoSpace
        if (!confirmed && metered()) return Start.Metered
        for (file in missing) {
            val expected = Expected()
            download.start(
                file.name,
                listOf(DownloadFile(file, sources.map { it + file.name }, verify = { expected.check(it) })),
                prepare = { dir.mkdirs(); expected.ask(sources.map { it + file.name }) },
            ) {
                mark(file).writeText(checkNotNull(expected.sha256))
                refresh()
            }
        }
        return Start.Started
    }

    fun cancel() = all.forEach { download.cancel(it.name) }

    fun delete() {
        cancel()
        scope.launch(Dispatchers.IO) {
            all.forEach { download.join(it.name) }
            all.forEach { mark(it).delete() }
            refresh()
            release()
            all.forEach { it.delete() }
        }
    }

    private fun refresh() { _installed.value = supported && all.all(::ready) }
    private fun mark(file: File) = File(file.path + ".sha256")
    private fun ready(file: File) = file.isFile && mark(file).isFile

    /** 来源报的大小和摘要。 */
    private inner class Expected {
        private var size: Long? = null
        var sha256: String? = null
            private set

        suspend fun ask(urls: List<String>) {
            var failure: Exception? = null
            // 大文件会转到存储主机上去;要的两个头在转之前的那次回应里
            val direct = http.newBuilder().followRedirects(false).build()
            for (url in urls) try {
                runInterruptible(Dispatchers.IO) {
                    direct.newCall(Request.Builder().url(url).head().build()).execute().use { r ->
                        if (r.code !in 200..399) throw IOException("HTTP ${r.code}")
                        sha256 = r.header("X-Linked-ETag")?.trim('"')?.takeIf { it.matches(SHA256) } ?: throw IOException("no checksum")
                        size = r.header("X-Linked-Size")?.toLongOrNull()
                    }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
            throw failure ?: IOException("no source")
        }

        fun check(file: File) = ApkIntegrity.verify(file, size, "sha256:$sha256")
    }

    companion object {
        /** MAI-UI-2B:2B 一档里看界面、指位置最准的开放模型(Apache-2.0);Q4_K_M 是手机上速度和质量折中的一档。 */
        const val LANGUAGE = "MAI-UI-2B.Q4_K_M.gguf"
        const val VISION = "MAI-UI-2B.mmproj-f16.gguf"

        /** 先官方地址;连不上(国内多半连不上)时换社区镜像,内容相同。 */
        val SOURCES = listOf("https://huggingface.co", "https://hf-mirror.com").map { "$it/mradermacher/MAI-UI-2B-GGUF/resolve/main/" }

        /** 两个文件约多大;真实大小下载时才知道,这里只用来提示和查空间。 */
        const val TOTAL_BYTES = 2_000_000_000L
        private const val SPACE_MARGIN = 300_000_000L
        private val SHA256 = Regex("[0-9a-f]{64}")
    }
}
