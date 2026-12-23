package com.wangzan101.mika.task

import com.wangzan101.mika.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 任务期间让 Mika 屏上的 App 不出声。PLAY_AUDIO 按「包 + 用户」设([AppAudioKey]),本来那份和另一份(分身、工作资料)分开静。
 *
 * - [beforeOpen]:Mika 要启动某个 App 时,发出启动之前先静上,开头几秒就没声;这一步失败先不报,等它真开出来再试。
 * - [opened]:Mika 屏上冒出一个 App(启动的目标,或从别的 App 里点开、另一份顶上来的):没静过就静,静不了记成「可能出声」。
 * - [notOpened]:启动被拒(没装、用户正用着…),提前静上又没开出来的那个马上还原,不让它在任务期间白白没声。
 * - [release]:用户接管时把这个 App 的声音还回去;之后再 [opened] 又会静上。
 * - [unmute]:用户明确恢复声音;这次任务里之后不再自动静它,即使接管交回也保持有声。
 * - [muteAgain]:用户明确再静上([unmute] 的反向);不走自动静音的判定,主屏上看得见也静着。
 * - [releaseShownOnMain]:已静的 App 跑到了用户主屏上看得见(用户自己打开、挪过去、通知点开):把声音还回去,
 *   不管任务此刻在干活、暂停还是等用户;它再回到 Mika 屏上时 [opened] 照常静上。
 * - [check]:每隔几秒核对一次系统报告的「此刻真在出声」。静上了却连着两次都在出声的,是这台手机的 PLAY_AUDIO 没拦住它:
 *   先走第二条路(给它的播放器套静音曲线),还在出声就记成「可能出声」;Mika 屏上在出声、还没静过的别的 App 照常静。
 *   小窗的声音按钮看 [silenced](真静着的),不只看静音命令成没成。系统不报静音原因(安卓 14 以前)时不核对,照命令结果算。
 *
 * 不碰的:Mika 自己;没有桌面入口的系统包(系统界面、选择框、权限框这一类,静了会连带系统的声音);
 * 用户此刻在主屏上看得见的(静音按包作用,静了用户手上的也没声)。
 * 收尾时由 [AudioMute.restoreAll] 一起还原,包括任务中途静上的。
 */
class AppMuter(
    private val audio: AudioMute,
    /** 这个包能不能静(见类说明的「不碰的」前两条)。 */
    private val mutable: (packageName: String) -> Boolean,
    /** 这个包([user] 那份,null 为本来那份)此刻在主屏上看得见。 */
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    /** 应该静却没静成:任务进度上提示「该 App 可能会出声」。 */
    private val failed: (packageName: String) -> Unit,
    /** [keys] 和屏 [displayId] 上的 App 里此刻真在出声的键;分不清(系统不报静音原因、读不到)时为 null。 */
    private val audible: (displayId: Int, keys: Set<String>) -> Set<String>? = { _, _ -> null },
) {
    /** 这次任务里已静上(还没还原)的键。 */
    private val muted = HashSet<String>()

    /** 启动前静上、还没见它开出来的键:启动被拒时据此还原。 */
    private val early = HashSet<String>()

    /** 用户明确恢复过声音的键;这次任务里不再自动静它。 */
    private val unmuted = HashSet<String>()

    /** 用户明确再静上的键([muteAgain]):主屏上看得见也不还原。 */
    private val forced = HashSet<String>()

    /** 上一次 [check] 时在出声的键。 */
    private var heardBefore: Set<String> = emptySet()

    /** 静上了、却连着两次 [check] 都在出声的键:PLAY_AUDIO 没拦住它。 */
    private val loud = HashSet<String>()

    /** 已走过第二条路(给播放器套静音曲线)的键;声音还回去时外壳一并撤掉,这里也忘掉。 */
    private val shaped = HashSet<String>()

    /** 核对后提示过「可能出声」的键,不每次核对都提示。 */
    private val warned = HashSet<String>()

    private val _silenced = MutableStateFlow<Set<String>>(emptySet())

    /** 此刻真静着的键:静上了,且核对下来没在出声。小窗的声音按钮按它显示。 */
    val silenced: StateFlow<Set<String>> = _silenced.asStateFlow()

    /** 用户明确恢复过声音、还没再静上的键(这次任务里不再自动静它)。 */
    private val _userUnmuted = MutableStateFlow<Set<String>>(emptySet())
    val userUnmuted: StateFlow<Set<String>> = _userUnmuted.asStateFlow()

    @Synchronized
    fun beforeOpen(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (key in muted || key in unmuted || !wanted(packageName) || onMainScreen(packageName, user)) return
        if (audio.mute(key)) {
            muted += key
            early += key
            publish()
        }
    }

    @Synchronized
    fun opened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (key in muted || key in unmuted || !wanted(packageName)) return
        // 用户在主屏上正用着它:不静,照实说它可能出声
        if (onMainScreen(packageName, user) || !audio.mute(key)) {
            failed(packageName)
            return
        }
        muted += key
        publish()
    }

    @Synchronized
    fun notOpened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (!early.remove(key)) return
        if (audio.restore(key)) forget(key)
    }

    /** 还原一个 App 的声音(用户接管);还原不了返回 false,留在记录里收尾时再试。 */
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key, force = true)) return false
        forget(key)
        forced -= key
        return true
    }

    /** 已静的 App 里此刻在主屏上看得见的(用户明确再静上的除外),把声音还回去;还原不了的留着下次再试。 */
    @Synchronized
    fun releaseShownOnMain() {
        (muted - forced).forEach { key ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@forEach
            if (onMainScreen(pkg, user) && audio.restore(key, force = true)) {
                forget(key)
                early -= key
            }
        }
    }

    /**
     * 用户明确恢复声音。成功后本次任务不再自动静它;失败时保留静音与持久化记录,
     * 重复点击可以重试,任务收尾的 restoreAll 也仍能恢复。
     */
    @Synchronized
    fun unmute(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.restore(key, force = true)) return false
        early -= key
        forget(key)
        forced -= key
        unmuted += key
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    /**
     * 用户明确再静上(小窗的反向操作)。不走自动静音的判定:显式意图优先,主屏上看得见的也静。
     * 成功后回到自动管理,与静音台账一致、收尾照常还原;失败保留恢复状态可重试。
     */
    @Synchronized
    fun muteAgain(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.mute(key)) return false
        early -= key
        unmuted -= key
        muted += key
        forced += key
        // 用户要它静:先按静上显示,之后的核对还听得到再照实改回来
        loud -= key
        _userUnmuted.value = unmuted.toSet()
        publish()
        return true
    }

    /**
     * 核对一次(任务进行中每隔几秒;规则见类说明)。系统读数在锁外取,免得等外壳时挡住别的静音操作。
     * 连着两次在出声才算数:刚静上、刚开始播的那一下,系统可能还没来得及记上静音原因。
     */
    fun check(displayId: Int) {
        val keys = synchronized(this) { muted.toSet() }
        val heard = audible(displayId, keys) ?: return
        // Mika 屏上在出声、还没静过的别的 App(同一屏上不在最前面的那个):第一次听到时照常静
        val newcomers = synchronized(this) { heard - muted - heardBefore }
        newcomers.forEach { key -> AppAudioKey.parse(key)?.let { (pkg, user) -> opened(pkg, user) } }
        synchronized(this) {
            val confirmed = HashSet<String>()
            for (key in heard) {
                if (key !in muted) continue
                val pkg = AppAudioKey.parse(key)?.first ?: continue
                val twice = key in heardBefore
                if (twice) confirmed += key
                when {
                    // 已套过静音曲线:新冒出来的播放器也套上;套过了还连着在出声,就是两条路都没拦住
                    key in shaped -> {
                        audio.silence(key)
                        if (twice) warn(key, pkg)
                    }
                    // PLAY_AUDIO 没拦住:走第二条路,下次核对再看;套不上就照实提示
                    twice -> {
                        shaped += key
                        if (!audio.silence(key)) warn(key, pkg)
                    }
                }
            }
            loud.clear()
            loud += confirmed
            heardBefore = heard
            publish()
        }
    }

    private fun warn(key: String, packageName: String) {
        if (warned.add(key)) failed(packageName)
    }

    /** 声音还回去了:不再算静着,也忘掉核对的结果(外壳恢复时已撤掉静音曲线)。 */
    private fun forget(key: String) {
        muted -= key
        loud -= key
        shaped -= key
        publish()
    }

    private fun publish() {
        _silenced.value = muted - loud
    }

    private fun wanted(packageName: String) = mutable(packageName)
}
