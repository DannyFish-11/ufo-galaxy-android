package com.wangzan101.mika.cap.phone.shell

/**
 * 「此刻真在出声」的规则(外壳一侧,不碰系统接口,单元测试直接测)。
 *
 * 系统的 AudioPlaybackConfiguration 里,播放器在播(started)不等于有声:被 PLAY_AUDIO 拦下的播放器照样是 started,
 * 安卓 14 起系统另外记着它被什么静掉了(getMutedBy / dumpsys 的 `mutedState:`,PLAY_AUDIO 拦下的是 appOps / opPlayAudio 那一位)。
 * 在播、且没被任何原因静掉的,才算真在出声;被静掉的(PLAY_AUDIO、App 自己把音量调到 0、音量曲线、整体静音、音量为 0)都不算。
 * 系统不报静音原因(安卓 14 以前)时分不清,一律答「不知道」,不拿 started 当出声,免得把已静上的误报成在出声。
 */
object AudiblePlayback {
    /** 一个播放器:[mutedBy] 是 MUTED_BY_* 位(0 为没被静掉),系统不报时为 null。 */
    data class Player(val piid: Int, val uid: Int, val started: Boolean, val mutedBy: Int?)

    /** 在出声的 uid;有在播的播放器却读不到它的静音原因时为 null(分不清)。 */
    fun audibleUids(players: List<Player>): Set<Int>? {
        val started = players.filter { it.started && it.uid >= 0 }
        if (started.any { it.mutedBy == null }) return null
        return started.filter { it.mutedBy == 0 }.mapTo(HashSet()) { it.uid }
    }

    /**
     * [candidates] 里(键 → 包名、用户)此刻在出声的键。uid 属于某个用户([PER_USER_RANGE] 一段),
     * 且这个 uid 下有这个包(共用 uid 的包算同一个),就算这一份在出声。
     */
    fun audibleKeys(audibleUids: Set<Int>, candidates: Map<String, Pair<String, Int>>, packagesOf: (uid: Int) -> Set<String>): Set<String> {
        if (audibleUids.isEmpty()) return emptySet()
        val owners = audibleUids.associateWith(packagesOf)
        return candidates.filterValues { (pkg, user) ->
            owners.any { (uid, pkgs) -> uid / PER_USER_RANGE == user && pkg in pkgs }
        }.keys
    }

    /**
     * 从 `dumpsys audio` 里读播放器(uid 被隐去、拿不到接口时的退路)。行里没有 `mutedState:` 的(安卓 14 以前)
     * 静音原因记为 null。读不到播放器那一段为 null。
     */
    fun parseDumpsys(dumpsys: String): List<Player>? {
        if (!dumpsys.contains(PLAYBACK_SECTION)) return null
        return dumpsys.lineSequence().filter { "AudioPlaybackConfiguration" in it }.mapNotNull { line ->
            val m = PLAYER.find(line) ?: return@mapNotNull null
            val uid = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            Player(
                piid = PIID.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1,
                uid = uid,
                started = m.groupValues[2] == "started",
                mutedBy = mutedState(line),
            )
        }.toList()
    }

    /** `mutedState:none` → 0;`mutedState:opPlayAudio clientVolume`(或系统自己加的别的原因)→ 非 0;没有这一项为 null。 */
    internal fun mutedState(line: String): Int? {
        val at = line.indexOf(MUTED_STATE)
        if (at < 0) return null
        val first = line.substring(at + MUTED_STATE.length).trim().substringBefore(' ')
        return when (first) {
            "" -> null
            "none" -> 0
            else -> 1
        }
    }

    // android.os.UserHandle.PER_USER_RANGE
    const val PER_USER_RANGE = 100_000
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private const val MUTED_STATE = "mutedState:"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
    private val PIID = Regex("""piid:(-?\d+)""")
}
