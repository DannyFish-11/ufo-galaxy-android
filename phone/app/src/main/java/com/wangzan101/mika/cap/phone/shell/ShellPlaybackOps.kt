package com.wangzan101.mika.cap.phone.shell

import com.wangzan101.mika.diag.MikaLog
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.VolumeShaper
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.PER_USER_RANGE
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TAG
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TASK_INFO

// 助手服务:核对静上的 App 是不是真没声;PLAY_AUDIO 拦不住时给它的播放器套静音曲线

private val CONFIG = AudioPlaybackConfiguration::class.java

/**
 * 此刻的播放器(含静音原因,见 [AudiblePlayback])。先问音频服务(带 MODIFY_AUDIO_ROUTING 才给出 uid 和静音原因,
 * getMutedBy 安卓 14 起才有);uid 被隐去时改读 `dumpsys audio`。都读不到为 null。
 */
internal fun ShellService.players(): List<AudiblePlayback.Player>? {
    val viaApi = runCatching {
        val mutedOf = runCatching { CONFIG.getMethod("getMutedBy") }.getOrNull()
        activeConfigs().map { c ->
            AudiblePlayback.Player(c.piid(), clientUid(c), playerState(c) == AppsAfterTask.PLAYER_STATE_STARTED, mutedOf?.invoke(c) as Int?)
        }
    }.onFailure { MikaLog.w(TAG, "playback configurations unavailable", it) }.getOrNull()
    if (viaApi != null && viaApi.none { it.uid < 0 }) return viaApi
    return sh("dumpsys", "audio").takeIf { it.first == 0 }?.second?.let(AudiblePlayback::parseDumpsys)
}

/** [ShellService.audibleApps] 的实现:[keys] 和 Mika 的屏 [displayId] 上的 App 里此刻真在出声的键。 */
internal fun ShellService.audibleKeysOn(displayId: Int, keys: Array<String>?): Array<String>? {
    val uids = AudiblePlayback.audibleUids(players() ?: return null) ?: return null
    val candidates = LinkedHashMap<String, Pair<String, Int>>()
    keys.orEmpty().forEach { k -> AppAudioKey.parse(k)?.let { (pkg, user) -> candidates[k] = pkg to (user ?: myUser) } }
    if (displayId >= 0 && ownDisplay(displayId)) {
        for (t in tasksOn(displayId)) {
            val user = runCatching { TASK_INFO.getField("userId").getInt(t) }.getOrDefault(myUser)
            packagesOf(t).filter { it !in ownPackages }.forEach { pkg -> candidates[AppsAfterTask.keyOf(pkg, user, myUser)] = pkg to user }
        }
    }
    return AudiblePlayback.audibleKeys(uids, candidates) { packagesForUid(it) }.toTypedArray()
}

/**
 * [ShellService.silencePlayers] 的实现:这份 App([user] 为空是本来那份)此刻在播的播放器,各套一条音量恒为 0 的
 * VolumeShaper(系统压低别的 App 声音走的也是这条路,和 PLAY_AUDIO 无关,App 自己调的音量不动)。套过的记下,[unsilence] 撤掉。
 */
internal fun ShellService.silenceApp(packageName: String, user: Int?): Boolean {
    val u = user ?: myUser
    val key = AppAudioKey.of(packageName, user)
    var done = 0
    for (c in activeConfigs()) {
        val uid = clientUid(c)
        if (uid < 0 || uid / PER_USER_RANGE != u || playerState(c) != AppsAfterTask.PLAYER_STATE_STARTED) continue
        if (packageName !in packagesForUid(uid)) continue
        if (applyShaper(c, 0f)) {
            synchronized(silencedPlayers) { silencedPlayers.getOrPut(key) { HashSet() } += c.piid() }
            done++
        }
    }
    return done > 0
}

/** 撤掉给这份 App 套的静音曲线(换成音量恒为 1 的同一条,等于没有);没套过不动。 */
internal fun ShellService.unsilence(packageName: String, user: Int?) {
    val piids = synchronized(silencedPlayers) { silencedPlayers.remove(AppAudioKey.of(packageName, user)) } ?: return
    runCatching { activeConfigs().filter { it.piid() in piids }.forEach { applyShaper(it, 1f) } }
        .onFailure { MikaLog.w(TAG, "cannot lift player silencing", it) }
}

private fun ShellService.activeConfigs(): List<AudioPlaybackConfiguration> =
    context.getSystemService(AudioManager::class.java).activePlaybackConfigurations

private fun ShellService.packagesForUid(uid: Int): Set<String> =
    runCatching { context.packageManager.getPackagesForUid(uid)?.toSet() }.getOrNull().orEmpty()

private fun clientUid(c: AudioPlaybackConfiguration): Int = CONFIG.getMethod("getClientUid").invoke(c) as Int
private fun playerState(c: AudioPlaybackConfiguration): Int = CONFIG.getMethod("getPlayerState").invoke(c) as Int
private fun AudioPlaybackConfiguration.piid(): Int = CONFIG.getMethod("getPlayerInterfaceId").invoke(this) as Int

/**
 * 经 PlayerProxy 给播放器套一条音量恒为 [volume] 的 VolumeShaper,编号固定为 [SHAPER_ID](系统保留段里没被占用的一个),
 * 再套同一编号时替换前一条。接口拿不到、播放器已释放时返回 false。
 */
private fun applyShaper(c: AudioPlaybackConfiguration, volume: Float): Boolean = runCatching {
    val proxy = CONFIG.getMethod("getPlayerProxy").invoke(c) ?: return false
    val builder = VolumeShaper.Configuration.Builder()
        .setCurve(floatArrayOf(0f, 1f), floatArrayOf(volume, volume))
        .setInterpolatorType(VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR)
        .setDuration(SHAPER_MS)
    VolumeShaper.Configuration.Builder::class.java.getMethod("setId", Int::class.javaPrimitiveType).invoke(builder, SHAPER_ID)
    proxy.javaClass.getMethod("applyVolumeShaper", VolumeShaper.Configuration::class.java, VolumeShaper.Operation::class.java)
        .invoke(proxy, builder.build(), VolumeShaper.Operation.PLAY)
    true
}.onFailure { MikaLog.w(TAG, "cannot apply volume shaper", it) }.getOrDefault(false)

/** 系统 VolumeShaper 编号是 0..15(1 压低别的 App、2 淡出、3、4 也有用处);取一个没用上的。 */
private const val SHAPER_ID = 13
private const val SHAPER_MS = 50L
