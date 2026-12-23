package com.wangzan101.mika.task

import com.wangzan101.mika.cap.phone.shell.AppAudioKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 静音规则:启动前静、中途冒出的新 App 静一次、另一份单独静、收尾全还原、没静成照实记下。 */
class AppMuterTest {
    /** 记下每一次写 PLAY_AUDIO 的假外壳;键是 [AppAudioKey]。 */
    private class FakeAudio : AudioPort {
        val modes = mutableMapOf<String, String>()
        val mutes = mutableListOf<String>()
        val failing = mutableSetOf<String>()
        override fun mode(packageName: String) = if (packageName in failing) null else modes[packageName] ?: "default"
        override fun mute(packageName: String): Boolean {
            if (packageName in failing) return false
            mutes += packageName
            modes[packageName] = "ignore"
            return true
        }
        override fun setMode(packageName: String, mode: String): Boolean {
            if (packageName in failing) return false
            modes[packageName] = mode
            return true
        }
        val silenced = mutableListOf<String>()
        var canSilence = true
        override fun silence(packageName: String): Boolean {
            silenced += packageName
            return canSilence
        }
    }

    private val audio = FakeAudio()
    private val store = MemoryMarker()
    private val record = AudioMute(audio, store)
    private val onMain = mutableSetOf<String>()
    private val failed = mutableListOf<String>()
    private val muter = AppMuter(
        record,
        mutable = { it != "mika.self" && it != "system.ui" },
        onMainScreen = { pkg, user -> AppAudioKey.of(pkg, user) in onMain },
        failed = { failed += it },
        audible = { _, _ -> heard },
    )
    /** 系统此刻报告在出声的键;null 为分不清。 */
    private var heard: Set<String>? = emptySet()

    @Test fun mutesBeforeLaunchAndDoesNotMuteAgainOnceOpened() {
        muter.beforeOpen("video.app", null)
        // 启动还没发出,已经静上了
        assertEquals(listOf("video.app"), audio.mutes)
        muter.opened("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        assertTrue(failed.isEmpty())
    }

    @Test fun refusedLaunchRestoresTheEarlyMute() {
        audio.modes["video.app"] = "allow"
        muter.beforeOpen("video.app", null)
        muter.notOpened("video.app", null)
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
        // 已经开出来过的,启动被拒不还原(它还在屏上)
        muter.beforeOpen("music.app", null)
        muter.opened("music.app", null)
        muter.notOpened("music.app", null)
        assertEquals("ignore", audio.modes["music.app"])
    }

    @Test fun earlyMuteFailureIsReportedOnlyWhenTheAppOpens() {
        audio.failing += "video.app"
        muter.beforeOpen("video.app", null)
        assertTrue(failed.isEmpty())
        muter.opened("video.app", null)
        assertEquals(listOf("video.app"), failed)
    }

    @Test fun newPackageMidTaskIsMutedOnce() {
        muter.beforeOpen("feed.app", null)
        muter.opened("feed.app", null)
        // 从目标 App 里点开的另一个 App:第一次看到就静,之后再看到不重复
        muter.opened("player.app", null)
        muter.opened("player.app", null)
        muter.opened("feed.app", null)
        assertEquals(listOf("feed.app", "player.app"), audio.mutes)
    }

    @Test fun copyInAnotherUserIsMutedSeparately() {
        muter.beforeOpen("chat.app", 10)
        muter.opened("chat.app", 10)
        assertEquals(listOf("chat.app@10"), audio.mutes)
        assertFalse("chat.app" in audio.modes)
        // 本来那份冒出来时另静一次
        muter.opened("chat.app", null)
        assertEquals(listOf("chat.app@10", "chat.app"), audio.mutes)
    }

    @Test fun restoreAllAtEndCoversEarlyAndMidTaskMutes() {
        audio.modes["feed.app"] = "allow"
        audio.modes["chat.app@10"] = "deny"
        muter.beforeOpen("feed.app", null)
        muter.opened("feed.app", null)
        muter.opened("player.app", null)
        muter.opened("chat.app", 10)
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["feed.app"])
        assertEquals("default", audio.modes["player.app"])
        assertEquals("deny", audio.modes["chat.app@10"])
        assertNull(store.saved)
    }

    @Test fun neverTouchesOwnOrSystemOrMainScreenApps() {
        muter.opened("mika.self", null)
        muter.opened("system.ui", null)
        onMain += "maps.app"
        muter.beforeOpen("maps.app", null)
        assertTrue(audio.mutes.isEmpty())
        // 用户在主屏上看得见的:不静,照实记下可能出声
        muter.opened("maps.app", null)
        assertTrue(audio.mutes.isEmpty())
        assertEquals(listOf("maps.app"), failed)
    }

    @Test fun midTaskFailureIsNoted() {
        audio.failing += "player.app"
        muter.opened("player.app", null)
        assertEquals(listOf("player.app"), failed)
    }

    @Test fun releaseForTakeoverThenMuteAgain() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.release("video.app", null))
        assertEquals("allow", audio.modes["video.app"])
        muter.opened("video.app", null)
        assertEquals("ignore", audio.modes["video.app"])
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
    }

    @Test fun manualUnmuteKeepsSoundUntilTaskEnd() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        assertEquals("allow", audio.modes["video.app"])
        // 用户明确要有声:再次打开、重新冒出和提前静音都不能改回去
        muter.opened("video.app", null)
        muter.beforeOpen("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        assertNull(store.saved)
        // 已经没有待恢复的静音,任务收尾也不会把用户的选择撤销
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
    }

    @Test fun manualMuteAgainRestoresAutomaticMutingAndTaskEndRestore() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        assertTrue(muter.muteAgain("video.app", null))
        assertEquals("ignore", audio.modes["video.app"])
        // 回到自动管理:再冒出来不重复静
        muter.opened("video.app", null)
        assertEquals(listOf("video.app", "video.app"), audio.mutes)
        // 再静上仍走台账,收尾把原模式还回去
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
    }

    @Test fun manualMuteAgainMutesEvenWhenVisibleOnMainScreen() {
        audio.modes["maps.app"] = "allow"
        onMain += "maps.app"
        muter.opened("maps.app", null)
        assertTrue(failed.isNotEmpty())
        assertTrue(muter.unmute("maps.app", null))
        // 用户显式再静:不受主屏可见性判定拦,与 unmute 的显式优先对称
        assertTrue(muter.muteAgain("maps.app", null))
        assertEquals("ignore", audio.modes["maps.app"])
    }

    @Test fun failedManualMuteAgainKeepsRestoreStateForRetry() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        audio.failing += "video.app"
        assertFalse(muter.muteAgain("video.app", null))
        assertTrue("video.app" in muter.userUnmuted.value)
        audio.failing -= "video.app"
        assertTrue(muter.muteAgain("video.app", null))
        assertTrue(muter.userUnmuted.value.isEmpty())
    }

    @Test fun userUnmutedFlowTracksManualToggles() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.userUnmuted.value.isEmpty())
        assertTrue(muter.unmute("video.app", null))
        assertEquals(setOf("video.app"), muter.userUnmuted.value)
        assertTrue(muter.muteAgain("video.app", null))
        assertTrue(muter.userUnmuted.value.isEmpty())
    }

    @Test fun manualUnmuteSurvivesTakeoverCycles() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        assertTrue(muter.unmute("video.app", null))
        // 后续接管交回仍会调用 opened;用户这次任务里的选择继续有效
        assertTrue(muter.release("video.app", null))
        muter.opened("video.app", null)
        assertTrue(muter.release("video.app", null))
        muter.opened("video.app", null)
        assertEquals(listOf("video.app"), audio.mutes)
        assertEquals("allow", audio.modes["video.app"])
    }

    @Test fun manualUnmuteWithoutLedgerAlsoSkipsFutureAutomaticMute() {
        assertTrue(muter.unmute("video.app", 10))
        muter.beforeOpen("video.app", 10)
        muter.opened("video.app", 10)
        assertTrue(audio.mutes.isEmpty())
        assertTrue(failed.isEmpty())
    }

    @Test fun failedManualUnmuteKeepsLedgerAndRepeatedClickRetries() {
        audio.modes["video.app"] = "allow"
        muter.beforeOpen("video.app", null)
        audio.failing += "video.app"
        assertFalse(muter.unmute("video.app", null))
        assertEquals("ignore", audio.modes["video.app"])
        assertEquals(mapOf("video.app" to "allow"), store.saved)
        // 启动被拒仍可按 early 记录重试;用户再点一次也同样能恢复
        audio.failing -= "video.app"
        assertTrue(muter.unmute("video.app", null))
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
    }

    @Test fun failedManualUnmuteRemainsCoveredByTaskEndRestore() {
        audio.modes["video.app"] = "allow"
        muter.opened("video.app", null)
        audio.failing += "video.app"
        assertFalse(muter.unmute("video.app", null))
        audio.failing -= "video.app"
        assertTrue(record.restoreAll())
        assertEquals("allow", audio.modes["video.app"])
        assertNull(store.saved)
    }

    // #1049:已静的 App 不论怎么到了用户主屏上(自己打开、挪过去、任务暂停中),都还它声音;回到 Mika 屏上再静
    @Test fun mutedAppsShownOnMainGetSoundBackAndAreMutedAgainWhenBack() {
        audio.modes["qq.app"] = "allow"
        audio.modes["video.app@10"] = "allow"
        muter.opened("qq.app", null)
        muter.opened("video.app", 10)
        onMain += "qq.app"
        onMain += "video.app@10"
        muter.releaseShownOnMain()
        assertEquals("allow", audio.modes["qq.app"])
        assertEquals("allow", audio.modes["video.app@10"])
        assertNull(store.saved)
        onMain.clear()
        muter.opened("qq.app", null)
        assertEquals("ignore", audio.modes["qq.app"])
    }

    // 用户在小窗明确再静上的,主屏上看得见也不还原
    @Test fun explicitMuteAgainStaysMutedOnMain() {
        audio.modes["qq.app"] = "allow"
        muter.opened("qq.app", null)
        assertTrue(muter.unmute("qq.app", null))
        assertTrue(muter.muteAgain("qq.app", null))
        onMain += "qq.app"
        muter.releaseShownOnMain()
        assertEquals("ignore", audio.modes["qq.app"])
    }

    @Test fun audioKeyRoundTrips() {
        assertEquals("a.app", AppAudioKey.of("a.app", null))
        assertEquals("a.app@999", AppAudioKey.of("a.app", 999))
        assertEquals("a.app" to null, AppAudioKey.parse("a.app"))
        assertEquals("a.app" to 999, AppAudioKey.parse("a.app@999"))
        assertNull(AppAudioKey.parse("a app; rm"))
    }

    // #1211:静音命令成功不等于没声。静上了却连着两次核对都在出声:先走第二条路,还在出声才提示,小窗按真实情况显示
    @Test fun mutedButStillAudibleTriesSecondPathThenWarns() {
        muter.opened("shop.app", null)
        assertEquals(setOf("shop.app"), muter.silenced.value)
        heard = setOf("shop.app")
        // 第一次听到不算数(系统可能还没记上静音原因)
        muter.check(1)
        assertEquals(setOf("shop.app"), muter.silenced.value)
        assertTrue(audio.silenced.isEmpty())
        // 连着第二次:PLAY_AUDIO 没拦住,套静音曲线,小窗改成有声,先不提示
        muter.check(1)
        assertEquals(listOf("shop.app"), audio.silenced)
        assertTrue(muter.silenced.value.isEmpty())
        assertTrue(failed.isEmpty())
        // 套上后还在出声:照实提示一次
        muter.check(1)
        muter.check(1)
        assertEquals(listOf("shop.app"), failed)
        assertTrue(muter.silenced.value.isEmpty())
        // 不出声了:回到静着
        heard = emptySet()
        muter.check(1)
        assertEquals(setOf("shop.app"), muter.silenced.value)
    }

    @Test fun secondPathThatWorksIsNotReported() {
        muter.opened("shop.app", null)
        heard = setOf("shop.app")
        muter.check(1)
        muter.check(1)
        heard = emptySet()
        muter.check(1)
        assertTrue(failed.isEmpty())
        assertEquals(setOf("shop.app"), muter.silenced.value)
        // 之后新开的播放器出声:马上也套上,一次听到不提示
        heard = setOf("shop.app")
        muter.check(1)
        assertEquals(listOf("shop.app", "shop.app"), audio.silenced)
        assertTrue(failed.isEmpty())
    }

    @Test fun secondPathUnavailableWarnsRightAway() {
        audio.canSilence = false
        muter.opened("shop.app", 10)
        heard = setOf("shop.app@10")
        muter.check(1)
        muter.check(1)
        assertEquals(listOf("shop.app"), failed)
        assertFalse("shop.app@10" in muter.silenced.value)
    }

    @Test fun unknownPlaybackChangesNothing() {
        muter.opened("shop.app", null)
        heard = null
        repeat(3) { muter.check(1) }
        assertEquals(setOf("shop.app"), muter.silenced.value)
        assertTrue(audio.silenced.isEmpty())
        assertTrue(failed.isEmpty())
    }

    @Test fun audibleAppOnScreenThatWasNeverMutedGetsMuted() {
        heard = setOf("player.app")
        muter.check(1)
        assertEquals(listOf("player.app"), audio.mutes)
        // 系统界面一类不碰
        heard = setOf("system.ui")
        muter.check(1)
        assertEquals(listOf("player.app"), audio.mutes)
    }

    @Test fun pipShowsSoundUnlessReallyMuted() {
        // 没静成、用户恢复过、交给用户的都不算静着
        audio.failing += "a.app"
        muter.opened("a.app", null)
        muter.opened("b.app", null)
        muter.opened("c.app", null)
        assertTrue(muter.unmute("b.app", null))
        assertEquals(setOf("c.app"), muter.silenced.value)
        assertTrue(muter.release("c.app", null))
        assertTrue(muter.silenced.value.isEmpty())
        assertTrue(muter.muteAgain("c.app", null))
        assertEquals(setOf("c.app"), muter.silenced.value)
    }
}
