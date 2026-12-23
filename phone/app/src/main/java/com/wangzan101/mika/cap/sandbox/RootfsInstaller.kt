package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import android.content.Context
import android.os.Build
import com.wangzan101.mika.settings.NetProxyStore
import com.wangzan101.mika.core.cap.sandbox.RootfsExtractor
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestInputStream
import java.security.MessageDigest

/** 随安装包自带的运行环境:assets 里的 tar.xz,版本与 SHA-256 由 tools/sandbox/build-runtime.py 生成。 */
class RuntimeBundle(
    val version: String,
    val sha256: String,
    /** 解出的普通文件总字节数与条目数上限(防止坏包把空间灌满)。 */
    val maxBytes: Long,
    val maxEntries: Int,
    val open: () -> InputStream,
) {
    companion object {
        fun bundled(context: Context): RuntimeBundle = RuntimeBundle(
            BundledRuntime.VERSION, BundledRuntime.SHA256,
            BundledRuntime.FILE_BYTES + BundledRuntime.FILE_BYTES / 4 + (64L shl 20), BundledRuntime.ENTRIES + 1000,
        ) { context.assets.open(BundledRuntime.ASSET) }
    }
}

/** 通知与设置页上显示的步骤名。 */
internal val InstallStep.label: String get() = when (this) {
    InstallStep.Check -> tr(R.string.install_check)
    InstallStep.Extract -> tr(R.string.install_extract)
    InstallStep.Configure -> tr(R.string.install_configure)
    InstallStep.Skills -> tr(R.string.install_skills)
    InstallStep.Done -> tr(R.string.result_completed)
}

/**
 * apk 失败输出里表示网络、下载临时出问题的字样(apk-tools 2 的 `apk_error_str`,libfetch 的错误都映射到这些;
 * 最后几条是 musl `strerror` 直接给出的套接字错误)。出现这些就值得下次再试,其它失败(选不出包、文件冲突、安装脚本出错等)重试也不会好。
 */
private val TRANSIENT_APK_ERRORS = listOf(
    "network connection aborted",
    "could not connect to server",
    "network error",
    "DNS lookup error",
    "remote server returned error",
    "operation timed out",
    "temporary error",
    "package mentioned in index not found",
    "Connection reset by peer",
    "Host is unreachable",
    "Network unreachable",
    "Network is down",
)

/** 这次 apk 失败是不是网络、下载这类下次可能就好的临时问题。 */
internal fun isTransientApkFailure(output: String): Boolean =
    TRANSIENT_APK_ERRORS.any { output.contains(it, ignoreCase = true) }

/**
 * 准备运行环境:检查 → 解出自带的根文件系统 → 配置 → 同步技能 → 完成。不联网。
 * 每步完成记进 [SandboxState],下次从记录那一步的下一步开始;失败时状态为 Broken(原因)并抛出。
 * 自带的版本变了(Mika 升级)就重新解包:解到新目录,校验通过后换上,工作区和家目录([SandboxDirs.home])不动;
 * 用户自己 `apk add` 过的包在允许联网时重装;下不到索引或下载失败(网络问题)就留着清单下次再试,其它原因装不上的包放弃。
 *
 * 参数除 [dirs]、[state]、[bundle] 外是测试用的接缝,默认值即真机行为。
 */
class RootfsInstaller(
    private val dirs: SandboxDirs,
    private val state: SandboxState,
    private val bundle: RuntimeBundle,
    private val abis: () -> List<String> = { Build.SUPPORTED_ABIS.toList() },
    private val freeBytes: () -> Long = { dirs.root.parentFile?.usableSpace ?: 0L },
    /** 跑 `libmikarun.so --self-test`,返回(退出码, 输出)。 */
    private val selfTest: suspend () -> Pair<Int, String> = { runSelfTest(dirs) },
    /** 宿主上这个 /proc 文件能不能读;读不到的生成替身。 */
    private val procReadable: (String) -> Boolean = ::hostCanRead,
    private val prepareDev: (File) -> Unit = { ProotDevices.prepareRootfsDev(it, dirs.gate) },
    /** 桥客户端脚本(装到 /usr/local/bin/mika);null = 安装包里没有,安装失败。 */
    private val clientScript: () -> ByteArray? = { null },
    private val dnsServers: () -> List<String> = { emptyList() },
    private val syncSkills: suspend () -> Unit = {},
    /** 换运行环境后重装用户装过的包:在沙箱里跑 `apk <参数>`,返回(退出码, 输出);不给时不重装。 */
    private val runApk: (suspend (List<String>) -> Pair<Int, String>)? = null,
) {
    private val fresh get() = File(dirs.root, "rootfs.new")
    private val old get() = File(dirs.root, "rootfs.old")
    private val pendingPackages get() = state.pendingPackageRestore
    /** 有待重装的包、而且现在能联网去装。 */
    private val restoreDue get() = runApk != null && pendingPackages.isFile && state.networkAllowed

    /** 和重置、技能同步、跑命令等一切写 `files/sandbox/` 的操作经 [SandboxTree] 互斥。 */
    suspend fun install(onProgress: (InstallStep, Int) -> Unit) = dirs.tree.exclusive {
        withContext(Dispatchers.IO) {
            val upToDate = state.installedVersion == bundle.version
            if (state.completedStep() == InstallStep.Done && state.status.value is SandboxStatus.Ready && upToDate) {
                // 补装期间独占着沙箱目录:显示成「准备中」,要用沙箱的先等它,而不是就绪了却卡在锁上
                if (restoreDue) {
                    state.installing(InstallStep.Configure.label, PERCENT.getValue(InstallStep.Configure))
                    try {
                        reinstallUserPackages()
                    } finally {
                        state.cleared()
                    }
                }
                onProgress(InstallStep.Done, 100)
                return@withContext
            }
            var step = state.completedStep()?.let { done -> STEPS.getOrNull(STEPS.indexOf(done) + 1) } ?: InstallStep.Check
            // 装好的是旧版本(Mika 升级了):从解包重来,旧的在新的解好之前照常留着
            if (state.completedStep() == InstallStep.Done && !upToDate) step = InstallStep.Check
            try {
                for (s in STEPS.drop(STEPS.indexOf(step))) {
                    onProgress(s, PERCENT.getValue(s))
                    state.installing(s.label, PERCENT.getValue(s))
                    run(s)
                    state.markStep(s, bundle.version)
                }
            } catch (e: CancellationException) {
                state.markBroken(tr(R.string.install_interrupted))
                throw e
            } catch (e: Exception) {
                state.markBroken(e.message ?: e.javaClass.simpleName)
                throw e
            } finally {
                state.cleared()
            }
        }
    }

    /** 删除整个 `files/sandbox/`(只读目录先改成可写,不跟随符号链接),回到未安装。 */
    suspend fun reset() = dirs.exclusiveWrite {
        state.resetting()
        try {
            // 这些目录沙箱里的命令碰得到:按句柄删,不跟进中途换成的链接
            deleteReachable(dirs.root)
            deleteReachable(dirs.tmp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 删不掉也把状态标成「损坏」并报出原因,而不是让 App 崩掉(#629)
            state.markBroken(tr(R.string.sandbox_reset_failed, e.message ?: e.javaClass.simpleName))
        } finally {
            state.cleared()
        }
    }

    private suspend fun run(s: InstallStep) {
        when (s) {
            InstallStep.Check -> check()
            InstallStep.Extract -> extractAndSwap()
            InstallStep.Configure -> configure()
            InstallStep.Skills -> syncSkills()
            InstallStep.Done -> deleteReachable(old)
        }
    }

    /**
     * 解到 `rootfs.new`,边解边算整个文件的 SHA-256;对得上才换上(旧的先改名再删),对不上全删。
     * 中途被杀:下次从解包重来,残留的 `rootfs.new` 先删掉。
     */
    private fun extractAndSwap() {
        RootfsExtractor.deleteTree(fresh)
        deleteReachable(old)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            DigestInputStream(BufferedInputStream(bundle.open(), 1 shl 16), digest).use { raw ->
                // 解包器读完会关流;这里还要把剩下的读完算校验,所以不让它关到 raw
                val keepOpen = object : FilterInputStream(raw) { override fun close() = Unit }
                RootfsExtractor.extractTar(XZInputStream(keepOpen), fresh, maxBytes = bundle.maxBytes, maxEntries = bundle.maxEntries)
                val buf = ByteArray(1 shl 16)
                while (raw.read(buf) >= 0) Unit // xz 尾部没读到的字节也要算进校验
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != bundle.sha256) throw IOException(tr(R.string.install_checksum))
        } catch (e: Exception) {
            RootfsExtractor.deleteTree(fresh)
            throw IOException(tr(R.string.install_unpack_failed, e.message), e)
        }
        if (Files.exists(dirs.rootfs.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            // 还没搬过家目录的(这版之前装的)先搬出来,再记下用户自己装过的包,然后才换
            dirs.ensureHome()
            val extra = userPackages(readWorld(dirs.rootfs), readWorld(fresh))
            // 和上次没重装完的合在一起(中途被杀、换上后又从解包重来时,旧的那份已经是新的了)
            val pending = (readPending() + extra).distinct()
            if (pending.isNotEmpty()) writePending(pending)
            Files.move(dirs.rootfs.toPath(), old.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        Files.move(fresh.toPath(), dirs.rootfs.toPath(), StandardCopyOption.ATOMIC_MOVE)
        deleteReachable(old)
    }

    private suspend fun check() {
        if ("arm64-v8a" !in abis()) throw IOException(tr(R.string.install_unsupported))
        val free = freeBytes()
        // 升级时新旧两份同时在盘上
        val need = 2 * bundle.maxBytes
        if (free < need) throw IOException(tr(R.string.install_no_space, need shr 20, free / (1 shl 20)))
        val (code, out) = selfTest()
        val lines = out.lines().map { it.trim() }
        if (code != 0 || lines.firstOrNull() != "mikarun ok") {
            throw IOException(tr(R.string.install_cannot_start, lines.lastOrNull { it.isNotEmpty() } ?: tr(R.string.install_exit_code, code)))
        }
        // 断网过滤器不可用不挡安装:联网关着时命令会被拒绝,这里只记下原因给设置页
        state.recordIsolation(lines.firstOrNull { it.startsWith("seccomp unavailable") }?.removePrefix("seccomp unavailable:")?.trim())
    }

    private suspend fun configure() {
        writeInRootfs("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n")
        writeInRootfs("etc/resolv.conf", dnsServers().ifEmpty { FALLBACK_DNS }.joinToString("") { "nameserver $it\n" })
        val client = clientScript() ?: throw IOException(tr(R.string.install_no_client))
        writeInRootfs("usr/local/bin/mika", client, executable = true)
        prepareDev(dirs.rootfs)
        writeProcStandIns()
        reinstallUserPackages()
    }

    /** 重装待重装清单里的包,只把还需要重试的包留给下次。 */
    private suspend fun reinstallUserPackages() {
        val apk = runApk?.takeIf { restoreDue } ?: return
        try {
            val packages = readPending()
            val remaining = if (packages.isEmpty()) packages else restore(apk, packages)
            if (remaining.isEmpty()) Files.deleteIfExists(pendingPackages.toPath())
            else if (remaining != packages) writePending(remaining)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w(TAG, "reinstalling user packages failed", e)
        }
    }

    /**
     * 先下索引:下不到算网络不通,整份留着。下到了先一起装(`apk add` 全有或全无);失败是网络、下载这类临时问题就整份留着下次再试,
     * 否则逐个装:逐个失败也只有临时问题留下,其余(新版 Alpine 里没有了、改名了、文件冲突、安装脚本出错等)记日志放弃,
     * 不让一个坏包拖住其他包、也不无限重试。
     */
    private suspend fun restore(apk: suspend (List<String>) -> Pair<Int, String>, packages: List<String>): List<String> {
        val (updated, updateOut) = apk(listOf("update", "-q"))
        if (updated != 0) {
            MikaLog.w(TAG, "package index unreachable ($updated), keeping $packages for later: ${updateOut.takeLast(2000)}")
            return packages
        }
        val (code, out) = apk(listOf("add", "-q") + packages)
        if (code == 0) return emptyList()
        if (isTransientApkFailure(out)) {
            MikaLog.w(TAG, "package download failed ($code), keeping $packages for later: ${out.takeLast(2000)}")
            return packages
        }
        if (packages.size == 1) {
            MikaLog.w(TAG, "dropping user package $packages ($code): ${out.takeLast(2000)}")
            return emptyList()
        }
        return packages.filter { name ->
            val (c, o) = apk(listOf("add", "-q", name))
            if (c == 0) return@filter false
            val keep = isTransientApkFailure(o)
            MikaLog.w(TAG, if (keep) "keeping $name for later ($c): ${o.takeLast(2000)}" else "dropping user package $name ($c): ${o.takeLast(2000)}")
            keep
        }
    }

    private fun writePending(packages: List<String>) {
        AtomicFiles.write(pendingPackages, packages.joinToString("\n", postfix = "\n"), durable = true)
    }

    private fun readPending(): List<String> = if (pendingPackages.isFile) worldEntries(pendingPackages.readText()) else emptyList()

    /** 根文件系统里的 /etc/apk/world(经关口读,不跟进链接);没有或读不了为空。 */
    private fun readWorld(rootfs: File): List<String> =
        runCatching { dirs.gate.openRead(rootfs, "etc/apk/world").use { String(it.input().readBytes(), Charsets.UTF_8) } }
            .map(::worldEntries).getOrDefault(emptyList())

    /** 根文件系统里的文件:经关口在同一目录写好新的再整份换上;原来那一项是链接(哪怕悬空)、硬链接都只是被换掉。 */
    private fun writeInRootfs(rel: String, text: String) = writeInRootfs(rel, text.toByteArray(), executable = false)

    private fun writeInRootfs(rel: String, bytes: ByteArray, executable: Boolean) {
        try {
            dirs.gate.replace(dirs.rootfs, rel, bytes, mode = if (executable) 493 /* 0755 */ else 420 /* 0644 */)
        } catch (e: com.wangzan101.mika.core.workspace.SandboxError) {
            throw IOException("$rel cannot be written in the rootfs (${e.code})")
        }
    }

    /** 删掉 [dir] 整棵树(它的上一层是 Mika 自己的目录);经关口按句柄逐层走。 */
    private fun deleteReachable(dir: File) {
        val parent = dir.parentFile ?: return
        dirs.gate.deleteTree(parent, dir.name)
    }

    /** 安卓不让普通 App 读的 /proc 文件,生成格式正确的静态替身,运行时绑过去。 */
    private fun writeProcStandIns() {
        RootfsExtractor.deleteTree(dirs.procStandIns)
        dirs.procStandIns.mkdirs()
        for ((name, content) in procStandInContents()) {
            if (!procReadable("/proc/$name")) File(dirs.procStandIns, name).writeText(content)
        }
    }

    companion object {
        private const val TAG = "RootfsInstaller"
        /** 每次 `apk` 的时限:下索引、下包。 */
        private const val RESTORE_TIMEOUT_SEC = 600

        /** world 文件里的条目(空白分隔,可带版本约束,如 `foo>=1.2`)。 */
        internal fun worldEntries(text: String): List<String> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

        /** 用户自己装过、新运行环境没自带的包:旧 world 比新 world 多出来的条目,按旧的顺序。 */
        internal fun userPackages(oldWorld: List<String>, newWorld: List<String>): List<String> {
            val bundled = newWorld.toSet()
            return oldWorld.filter { it !in bundled }.distinct()
        }

        private val STEPS = InstallStep.entries.toList()
        private val PERCENT = mapOf(
            InstallStep.Check to 0, InstallStep.Extract to 5, InstallStep.Configure to 90, InstallStep.Skills to 95, InstallStep.Done to 100,
        )

        /** 真机用的安装器:自带的运行环境、assets 里的桥客户端、当前网络的 DNS。 */
        fun create(context: Context): RootfsInstaller {
            val app = context.applicationContext
            val dirs = SandboxDirs(app)
            return RootfsInstaller(
                dirs, SandboxState.get(app), RuntimeBundle.bundled(app),
                clientScript = { runCatching { app.assets.open("sandbox/mika").use { it.readBytes() } }.getOrNull() },
                dnsServers = { AndroidSandbox.dns(app) },
                syncSkills = { SkillsSync.sync(dirs) },
                runApk = { args ->
                    val network = SandboxState.get(app).networkAllowed
                    launchApk(dirs, network, if (network) NetProxyStore.get(app).get() else "", args)
                },
            )
        }

        /** 在(已换上、已配置好的)沙箱里跑 `apk <args>`;参数直接作为 argv 传,不拼进命令。 */
        private suspend fun launchApk(dirs: SandboxDirs, network: Boolean, proxy: String, args: List<String>): Pair<Int, String> {
            val ws = File(dirs.tmp, "apk-restore")
            dirs.ensureBindSources(ws)
            val cmd = ProcRunner.argv(
                dirs, ws, "", RESTORE_TIMEOUT_SEC, network, dirs.procStandIns.list()?.sorted().orEmpty(),
                listOf("/bin/sh", "-c", "exec apk \"\$@\"", "sh") + args,
            )
            val o = AndroidSandbox.launch(cmd, ProcRunner.env(dirs, null, null, "", proxy), RESTORE_TIMEOUT_SEC * 1000L + 10_000)
            return o.exitCode to String(o.output, Charsets.UTF_8)
        }

        private fun hostCanRead(path: String): Boolean = runCatching { File(path).inputStream().use { it.read() }; true }.getOrDefault(false)

        private suspend fun runSelfTest(dirs: SandboxDirs): Pair<Int, String> {
            val o = AndroidSandbox.launch(listOf(dirs.lib("libmikarun.so").path, "--self-test"), emptyMap(), 15_000)
            return o.exitCode to String(o.output, Charsets.UTF_8)
        }

        private fun procStandInContents(): Map<String, String> {
            val cpus = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val bootSec = System.currentTimeMillis() / 1000
            return linkedMapOf(
                "stat" to buildString {
                    append("cpu  0 0 0 0 0 0 0 0 0 0\n")
                    for (i in 0 until cpus) append("cpu$i 0 0 0 0 0 0 0 0 0 0\n")
                    append("intr 0\nctxt 0\nbtime $bootSec\nprocesses 1\nprocs_running 1\nprocs_blocked 0\nsoftirq 0 0 0 0 0 0 0 0 0 0 0\n")
                },
                "loadavg" to "0.00 0.00 0.00 1/1 1\n",
                "uptime" to "1.00 1.00\n",
                "version" to "Linux version ${System.getProperty("os.version") ?: "0"} (mika@sandbox) #1 SMP PREEMPT\n",
                "vmstat" to "nr_free_pages 0\nnr_inactive_anon 0\nnr_active_anon 0\nnr_inactive_file 0\nnr_active_file 0\npgpgin 0\npgpgout 0\npswpin 0\npswpout 0\n",
            )
        }
    }
}
