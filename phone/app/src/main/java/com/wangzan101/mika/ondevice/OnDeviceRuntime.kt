package com.wangzan101.mika.ondevice

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.wangzan101.mika.core.agent.ondevice.LlamaServer
import com.wangzan101.mika.core.agent.ondevice.OnDeviceModel
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.download.VerifiedDownload
import com.wangzan101.mika.settings.OnDeviceChat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 手机自己的模型:要用时拉起随 APK 带的 `llama-server`,等模型装进内存,一阵子没人用就停掉——它占一两个 GB 内存,
 * 不能一直开着。只听 127.0.0.1,端口和口令每次启动现取:手机上别的 App 也能连本机端口。
 */
class OnDeviceRuntime(
    private val binary: File?,
    private val language: File,
    private val vision: File,
    override val installed: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val idleStopMs: Long = IDLE_STOP_MS,
    private val launch: (List<String>, Map<String, String>) -> Process = ::startProcess,
) : OnDeviceChat {
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(LlamaServer.TIMEOUT_SEC.toLong(), TimeUnit.SECONDS).build()

    private class Running(val process: Process, val endpoint: LlamaServer.Endpoint)

    private val lock = Mutex()
    @Volatile private var running: Running? = null
    private var idle: Job? = null

    override fun model(): ChatModel? =
        if (installed.value && binary != null) OnDeviceModel(LlamaServer(http, CONTEXT_TOKENS, ::ready)) else null

    /** 服务起来、答得了话了;起不来抛 [ModelError.ModelNotAvailable](重试也没用)。 */
    private suspend fun ready(): LlamaServer.Endpoint = lock.withLock {
        idle?.cancel()
        try {
            running?.takeIf { it.process.isAlive }?.let { return it.endpoint }
            stop()
            if (!installed.value || binary == null) throw ModelError.ModelNotAvailable(OnDeviceModel.NAME, "not installed")
            val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
            val endpoint = LlamaServer.Endpoint("http://127.0.0.1:$port", UUID.randomUUID().toString())
            val began = System.currentTimeMillis()
            val process = try {
                launch(command(binary, port), mapOf("LLAMA_API_KEY" to endpoint.key))
            } catch (e: IOException) {
                throw ModelError.ModelNotAvailable(OnDeviceModel.NAME, "cannot start: ${e.message}")
            }
            running = Running(process, endpoint)
            val up = withTimeoutOrNull(READY_TIMEOUT_MS) {
                while (process.isAlive) {
                    if (healthy(endpoint)) return@withTimeoutOrNull true
                    delay(POLL_MS)
                }
                false
            } == true
            Log.i(TAG, "llama-server ready=$up after ${System.currentTimeMillis() - began} ms")
            if (!up) {
                stop()
                throw ModelError.ModelNotAvailable(OnDeviceModel.NAME, "did not become ready")
            }
            endpoint
        } finally {
            idle = scope.launch {
                delay(idleStopMs)
                lock.withLock { stop() }
            }
        }
    }

    /** 停掉进程(删模型文件之前、闲下来之后)。 */
    fun stop() {
        running?.process?.destroy()
        running = null
    }

    private suspend fun healthy(endpoint: LlamaServer.Endpoint): Boolean = runInterruptible(Dispatchers.IO) {
        runCatching { http.newCall(Request.Builder().url("${endpoint.url}/health").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    private fun command(binary: File, port: Int) = listOf(
        binary.path, "-m", language.path, "--mmproj", vision.path, "--host", "127.0.0.1", "--port", "$port",
        "-c", "$CONTEXT_TOKENS",
        // 一次只答一个:默认会开几个并行槽,把上下文窗口分薄
        "-np", "1",
        // 大核一般就几个;线程多了会落到小核上,每一步都要等最慢的那个
        "-t", "4",
        // 默认会拿最多 8 GB 内存存历次提示词的状态,手机上不行
        "--cache-ram", "0", "--no-webui",
    )

    companion object {
        private const val TAG = "MikaOnDevice"
        const val CONTEXT_TOKENS = 4096
        /** 一次回答最多 [LlamaServer.TIMEOUT_SEC];停得比它晚,不会停在半句话上。 */
        private const val IDLE_STOP_MS = 5 * 60_000L
        /** 一个多 GB 从闪存读进内存,慢的机器要十几秒。 */
        private const val READY_TIMEOUT_MS = 90_000L
        private const val POLL_MS = 300L

        /** App 里的一份:文件和运行时。 */
        fun create(context: Context, scope: CoroutineScope): Pair<OnDeviceFiles, OnDeviceRuntime> {
            val features = LlamaBinary.features(runCatching { File("/proc/cpuinfo").readText() }.getOrDefault(""))
            val binary = LlamaBinary.pick(features)?.let { File(context.applicationInfo.nativeLibraryDir, it) }?.takeIf { it.canExecute() }
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val http = NetProxy.shared.client(OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS))
            lateinit var runtime: OnDeviceRuntime
            val files = OnDeviceFiles(
                File(context.filesDir, "models"), http, VerifiedDownload(http), supported = binary != null,
                // 拿不到网络信息时按计费处理,宁可多问一次
                metered = { connectivity?.isActiveNetworkMetered ?: true }, scope = scope, release = { runtime.stop() },
            )
            runtime = OnDeviceRuntime(binary, files.language, files.vision, files.installed, scope)
            return files to runtime
        }

        private fun startProcess(command: List<String>, env: Map<String, String>): Process {
            val process = ProcessBuilder(command).redirectErrorStream(true).apply { environment().putAll(env) }.start()
            // 它的日志很多,不读走管道会写满、把它卡住
            Thread({ runCatching { process.inputStream.use { s -> val b = ByteArray(8192); while (s.read(b) >= 0) Unit } } }, "llama-server-log")
                .apply { isDaemon = true }.start()
            return process
        }
    }
}

/**
 * APK 里带的两份 `llama-server`(`app/llama-server.gradle` 编的),按处理器认得的指令挑。
 * 它们以 `lib*.so` 的名字放在 jniLibs 里:只有装到 nativeLibraryDir 的文件才允许执行,自己数据目录里的不行。
 */
internal object LlamaBinary {
    private const val BASE = "libllama-server.so"
    private const val I8MM = "libllama-server-i8mm.so"

    /** 一份都跑不了返回 null:硬拉起来只会以非法指令崩掉。特性读不出来时按能跑基本那份处理。 */
    fun pick(features: Set<String>): String? = when {
        features.isEmpty() -> BASE
        !features.containsAll(setOf("asimddp", "asimdhp", "atomics")) -> null
        "i8mm" in features -> I8MM
        else -> BASE
    }

    /** `/proc/cpuinfo` 里所有核共有的指令特性。 */
    fun features(cpuinfo: String): Set<String> = cpuinfo.lineSequence()
        .filter { it.substringBefore(':').trim().equals("Features", ignoreCase = true) }
        .map { it.substringAfter(':').trim().split(Regex("\\s+")).filter(String::isNotEmpty).toSet() }
        .reduceOrNull { a, b -> a intersect b }.orEmpty()
}
