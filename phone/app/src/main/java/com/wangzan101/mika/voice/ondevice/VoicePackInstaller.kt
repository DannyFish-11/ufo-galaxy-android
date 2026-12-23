package com.wangzan101.mika.voice.ondevice

import android.content.Context
import android.net.ConnectivityManager
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.about.ApkIntegrity
import com.wangzan101.mika.about.MirrorSettings
import com.wangzan101.mika.about.UpdateMirrors
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.download.DownloadFile
import com.wangzan101.mika.download.DownloadProgress
import com.wangzan101.mika.download.DownloadUrls
import com.wangzan101.mika.download.VerifiedDownload
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 语音包的下载和删除,设置页的语音包行调它(本身没有界面)。
 *
 * - **同一个包同时只有一个下载**:第二个请求不排队,`download` 返回 false;[busy] 可以给界面判断。
 *   删除不算第二个请求:它先取消正在跑的下载,等任务彻底结束,再删。
 * - 下载经 [VoicePackStore] 建 staging、全部通过后 [VoicePackStore.commit] 一次生效,再把模型写进语音目录
 *   ([VoiceCatalogStore.installVoicePack])。失败、取消都 [VoicePackStore.abandon],staging 不留;提交失败时旧版本照用、目录不变。
 *   `commit` 在新版本改名生效后删旧版本时也可能抛错,这时重新看一眼 [VoicePackStore.installed]:装上了就算成功
 *   (残留的旧版本由下次启动的 `cleanup` 清掉)。
 * - 下载只在用户点按时开始([download] 不会被别处自动调用);走应用代理,不绑定 Wi-Fi。开始前界面先调 [preflight]。
 * - 删除时的文件操作在 [io] 上。
 */
class VoicePackInstaller(
    private val catalog: VoicePackCatalog,
    private val store: VoicePackStore,
    private val download: VerifiedDownload,
    private val mirrors: () -> MirrorSettings,
    /** 当前网络是否按流量计费;产品里是 `ConnectivityManager.isActiveNetworkMetered()`。 */
    private val metered: () -> Boolean,
    private val voiceCatalog: VoiceCatalogStore,
    private val engines: OnDeviceEngines,
    private val backends: OnDeviceBackends = OnDeviceBackends(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** 下载前检查的结果;顺序是设备不支持 → 空间不够 → 按流量计费要确认。 */
    sealed interface Preflight {
        data object Ready : Preflight
        /** 按流量计费的网络:先告诉用户要下 [bytes] 字节,确认后再 [download]。 */
        data class ConfirmMetered(val bytes: Long) : Preflight
        data class NoSpace(val needed: Long, val free: Long) : Preflight
        data object UnsupportedDevice : Preflight
    }

    /** 每个包一把锁:下载从开始到任务彻底结束、删除时都拿着它。 */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(entry: VoicePackEntry) = locks.getOrPut(entry.id) { Mutex() }

    /** 这个包有下载在进行。 */
    fun busy(entry: VoicePackEntry): Boolean = lock(entry).isLocked

    /**
     * 一个文件的下载来源,按顺序:用户的镜像(开着时,用户排的顺序)+ Release 地址、官方 Release 地址、上游固定提交地址。
     * 每个都过 [DownloadUrls.requireTrusted];不合格的(比如用户填了个不是 HTTPS 的镜像)直接不用。
     */
    fun sources(entry: VoicePackEntry, file: VoicePackFile): List<String> {
        val settings = mirrors()
        val release = catalog.releaseUrl(entry, file)
        val upstream = catalog.upstreamUrl(entry, file)
        val candidates = UpdateMirrors.candidates(release, settings).map { it to release } + (upstream to upstream)
        return candidates.filter { (url, official) ->
            try {
                DownloadUrls.requireTrusted(url, official, settings.mirrors, null)
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }.map { it.first }.distinct()
    }

    fun preflight(entry: VoicePackEntry): Preflight {
        if (!supported(entry)) return Preflight.UnsupportedDevice
        space(entry)?.let { (needed, free) -> return Preflight.NoSpace(needed, free) }
        if (metered()) return Preflight.ConfirmMetered(entry.totalBytes)
        return Preflight.Ready
    }

    /**
     * 开始下载(用户点「下载」,[preflight] 之后)。这个包已经有下载在进行时什么都不做,返回 false;
     * 一个可用的来源都没有时也返回 false。进度看 [progress]。
     *
     * 在调用线程上只拿这个包的锁、算地址(第一次会读镜像设置),不碰 staging:建 staging(会删上次的残留)在下载任务里、
     * 后台线程上做。锁一直拿到任务彻底结束;放弃 staging、放开锁挂在任务自己的结束上([VerifiedDownload.start] 的 onEnd),
     * 不靠另起的协程,所以 scope 被取消也不会漏掉。
     */
    fun download(entry: VoicePackEntry): Boolean {
        val lock = lock(entry)
        if (!lock.tryLock()) return false
        var started = false
        try {
            val sources = entry.files.map { sources(entry, it) }
            if (sources.any { it.isEmpty() }) return false
            val staging = store.stagingPath(entry)
            val files = entry.files.mapIndexed { i, f ->
                DownloadFile(File(staging, f.name), sources[i], verify = { verify(it, f) }, size = f.size)
            }
            started = download.start(
                key(entry), files,
                prepare = {
                    // 空的新目录,登记为正在用;只有锁住的这一个操作会碰它
                    check(store.stagingDir(entry) == staging) { "unexpected staging dir" }
                },
                onEnd = {
                    // 成功时 staging 已改名走,这一步什么都不做;失败、取消时清掉 staging、撤销登记。
                    try {
                        store.abandon(entry)
                    } finally {
                        lock.unlock()
                    }
                },
            ) { install(entry, staging) }
        } finally {
            // 没开始(没来源、key 被占、start 抛错):staging 还没建,只放开锁
            if (!started) lock.unlock()
        }
        return started
    }

    fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress> = download.progress(key(entry))

    /** 取消下载;staging 在任务彻底停下后清掉,之后 [busy] 变回 false。 */
    fun cancel(entry: VoicePackEntry) = download.cancel(key(entry))

    /**
     * 删掉这个包:有下载先取消并等它彻底停下;再释放加载的模型、删文件、从语音目录去掉
     * (选中的是它时语音输入回到「自动」)。删文件出错照样从目录去掉,错误再往外抛。
     */
    suspend fun delete(entry: VoicePackEntry) {
        download.cancel(key(entry))
        val lock = lock(entry)
        lock.lock()
        try {
            download.join(key(entry))
            engines.release(entry.id)
            withContext(io) {
                try {
                    store.abandon(entry)
                    store.delete(entry.id)
                } finally {
                    voiceCatalog.removeVoicePack(entry.id)
                }
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * 提交 staging 并写进语音目录,再释放这个包已加载的模型(换了版本时旧模型不留在内存里,下次用到加载新的)。
     * 提交抛错时,staging 已经不在(改名生效了)且新版本装全,说明是之后删旧版本出错,算成功;
     * 否则往外抛,旧版本和目录不动。同一版本重新下载时改名失败,旧的那份会被挪回原处,`installed` 也不为空,
     * 所以只看 `installed` 不够,要看 staging 还在不在。
     */
    private fun install(entry: VoicePackEntry, staging: File) {
        try {
            store.commit(entry, staging)
        } catch (e: IOException) {
            if (staging.exists() || store.installed(entry) == null) throw e
        }
        voiceCatalog.installVoicePack(entry)
        engines.release(entry.id)
    }

    private fun verify(file: File, manifest: VoicePackFile) = ApkIntegrity.verify(file, manifest.size, "sha256:" + manifest.sha256)

    private fun supported(entry: VoicePackEntry): Boolean =
        backends.find(entry.backend)?.let { it.supports(entry.family) && it.abiSupported() } == true

    /** 空间不够时返回(需要, 可用)。 */
    private fun space(entry: VoicePackEntry): Pair<Long, Long>? {
        val needed = entry.totalBytes + VoicePackStore.SPACE_MARGIN
        val free = store.freeBytes()
        return if (free < needed) needed to free else null
    }

    companion object {
        fun key(entry: VoicePackEntry) = "voice-pack:${entry.id}"

        /**
         * App 启动时、[VoicePackStore.cleanup] 之后调(后台线程):文件装着(哪个版本都行)、语音目录里却没有模型的包补登记。
         * 提交把新版本改名生效后、写进语音目录前进程被杀,就会是这样;不补的话包装着却选不了。已登记的不动、不写。
         */
        fun restoreInstalled(catalog: VoicePackCatalog, store: VoicePackStore, voiceCatalog: VoiceCatalogStore) {
            voiceCatalog.restoreVoicePacks(catalog.packs.filter { store.installedAny(it) != null })
        }

        @Volatile
        private var shared: VoicePackInstaller? = null

        /** App 里共用的一份(和 [VoiceModelEnvironment] 共用同一个 [VoicePackStore]、清单和语音目录)。 */
        fun get(context: Context): VoicePackInstaller = shared ?: synchronized(this) {
            shared ?: create(context.applicationContext).also { shared = it }
        }

        private fun create(context: Context): VoicePackInstaller {
            val env = VoiceModelEnvironment.get(context)
            val app = context as MikaApp
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            return VoicePackInstaller(
                catalog = env.voicePackCatalog!!(),
                store = env.voicePacks!!,
                // 走应用代理(含 SOCKS),不绑定 Wi-Fi:下载只在用户点按时开始
                download = VerifiedDownload(NetProxy.shared.client(OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS))),
                mirrors = app.updateMirrors::snapshot,
                // 拿不到网络信息时按计费处理,宁可多问一次
                metered = { connectivity?.isActiveNetworkMetered ?: true },
                voiceCatalog = env.catalog,
                engines = OnDeviceEngines.shared,
            )
        }
    }
}
