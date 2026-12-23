package com.wangzan101.mika.core.device

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DeviceAccessTest {
    private fun TestScope.access(port: DeviceAccessPort, store: DeviceAccessStore, pollMs: Long = 150,
        waitMs: Long = 5_000) = DeviceAccess(port, store, pollMs, waitMs) { testScheduler.currentTime }

    private class Store : DeviceAccessStore {
        override var enabled = true
        override var localEnabled = false
        override val credentialConfigured get() = kind != null
        override var attemptBlocked = false
        var localBlocked = false
        var kind: CredentialKind? = CredentialKind.Pin
        var last: DeviceCredential? = null
        var beginHook: () -> Unit = {}
        var beginLocalHook: () -> Unit = {}
        override fun credential() = kind?.let { DeviceCredential(it, if (it == CredentialKind.Pin) "123456".toCharArray() else "Test pass!".toCharArray()).also { last = it } }
        override fun beginAttempt(credential: DeviceCredential): Boolean {
            if (attemptBlocked || !enabled) return false
            attemptBlocked = true
            beginHook()
            return true
        }
        override fun beginLocalAttempt(): Boolean {
            if (localBlocked || !localEnabled) return false
            localBlocked = true
            beginLocalHook()
            return true
        }
        override fun completeAttempt(credential: DeviceCredential) { attemptBlocked = false; localBlocked = false }
        override fun releaseAttempt(local: Boolean) { if (local) localBlocked = false else attemptBlocked = false }
    }
    private class Port : DeviceAccessPort {
        var current = DeviceState(false, true, true, true, true, true)
        var wakes = 0
        var dismisses = 0
        var reveals = 0
        var fallbacks = 0
        var entries = 0
        var inputWorks = true
        var readyTarget = true
        var suspendInput = false
        var falselyReportsWake = false
        var wakeReturns = true
        var wakeHook: () -> Unit = {}
        var targetHook: () -> Unit = {}
        var panelReveal: suspend (Boolean, () -> Boolean) -> Boolean = { _, _ -> false }
        var panels = 0
        var showing = false
        var revealSent = true
        var dismissHook: () -> Unit = {}
        var dismissDelay = 0L
        var scanDelay = 0L
        var revealDelay = 0L
        var scans = 0
        var visibleKind: CredentialKind? = null
        var detect: (() -> CredentialKind?)? = null
        var diagnostics: List<String> = emptyList()
        var probeReturnsNull = false
        var stateDelayAfterWake = 0L
        var readsAfterWake = 0
        override suspend fun state(): DeviceState {
            if (wakes > 0) {
                readsAfterWake++
                delay(stateDelayAfterWake)
            }
            return current
        }
        override suspend fun wake(): Boolean {
            wakes++
            if (!falselyReportsWake) current = current.copy(interactive = true)
            wakeHook()
            return wakeReturns
        }
        override suspend fun dismiss(): Boolean {
            dismisses++
            delay(dismissDelay)
            dismissHook()
            if (!current.secure) current = current.copy(keyguardShowing = false, deviceLocked = false)
            return true
        }
        override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean) =
            panelReveal(afterWake, authorized).also { panels++ }
        override suspend fun credentialShowing() = showing
        override suspend fun revealCredential(): Boolean { reveals++; delay(revealDelay); return revealSent }
        override suspend fun revealCredentialFallback(): Boolean { fallbacks++; return true }
        override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? {
            scans++
            delay(scanDelay)
            targetHook()
            if (probeReturnsNull) return null
            val detected = detect?.invoke() ?: visibleKind
            return CredentialProbe(readyTarget && (detected == null || detected == kind), detected, diagnostics)
        }
        override suspend fun enter(credential: DeviceCredential): Boolean {
            entries++
            if (suspendInput) awaitCancellation()
            delay(20)
            if (refusesKeys) return false
            if (inputWorks) current = current.copy(keyguardShowing = false, deviceLocked = false)
            return true
        }
        /** 系统以缺权限拒绝按键:enter 失败,一个键都没进锁屏。 */
        var refusesKeys = false
        override suspend fun keysRefused() = refusesKeys
    }

    @Test fun disabledAndUnavailableNeverSendInput() = runTest {
        val p = Port(); val s = Store(); val d = access(p, s)
        s.enabled = false
        assertEquals("disabled", d.unlock().status)
        s.enabled = true; p.current = p.current.copy(helperAvailable = false)
        assertEquals("helper_unavailable", d.unlock().status)
        p.current = p.current.copy(helperAvailable = true, userUnlocked = false)
        assertEquals("first_unlock_required", d.unlock().status)
        assertEquals(0, p.wakes + p.dismisses + p.entries)
    }

    @Test fun sourceAuthorizationCannotGrantOrChangeTheDevicePermission() = runTest {
        val p = Port(); val s = Store(); val d = access(p, s)
        assertEquals("disabled", d.unlock { false }.status)
        assertTrue(s.enabled)
        s.enabled = false
        assertEquals("disabled", d.unlock { true }.status)
        assertEquals(0, p.wakes + p.dismisses + p.reveals + p.entries)
        assertNull(s.last)
        // 拒绝某个来源不会影响已有的定时任务/MCP 调用。
        s.enabled = true
        assertEquals("unlocked", d.unlock().status)
        assertEquals(1, p.entries)
    }

    @Test fun sourceRevokedWhileQueuedIsCheckedAfterAcquiringTheMutex() = runTest {
        var authorized = true
        val p = Port().apply { suspendInput = true }
        val s = Store(); val d = access(p, s)
        val first = launch { d.unlock() }
        runCurrent()
        val queued = async { d.unlock { authorized } }
        runCurrent()
        authorized = false
        first.cancel(); first.join()
        assertEquals("disabled", queued.await().status)
        assertEquals(1, p.wakes)
        assertEquals(1, p.dismisses)
        assertEquals(1, p.entries)
        assertTrue(s.attemptBlocked)
    }

    @Test fun sourceRevokedDuringWakeDoesNotDismissOrLoadTheCredential() = runTest {
        var authorized = true
        val p = Port().apply { wakeHook = { authorized = false } }
        val s = Store()
        assertEquals("disabled", access(p, s).unlock { authorized }.status)
        assertEquals(1, p.wakes)
        assertEquals(0, p.dismisses + p.reveals + p.entries)
        assertNull(s.last)
        assertFalse(s.attemptBlocked)
    }

    @Test fun sourceRevokedDuringTargetPollingDoesNotRevealOrEnter() = runTest {
        var authorized = true
        var polls = 0
        val p = Port().apply {
            readyTarget = false
            targetHook = { if (++polls == 2) authorized = false }
        }
        val s = Store()
        assertEquals("disabled", access(p, s, 10, 50).unlock { authorized }.status)
        assertEquals(0, p.reveals + p.entries)
        assertFalse(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun sourceRevokedWhenTargetBecomesReadyDoesNotStartAnAttempt() = runTest {
        var authorized = true
        val p = Port().apply { targetHook = { authorized = false } }
        val s = Store()
        assertEquals("disabled", access(p, s).unlock { authorized }.status)
        assertEquals(0, p.entries)
        assertFalse(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun sourceRevokedAfterAttemptReservationKeepsTheLatchWithoutTyping() = runTest {
        var authorized = true
        val p = Port()
        val s = Store().apply { beginHook = { authorized = false } }
        assertEquals("disabled", access(p, s).unlock { authorized }.status)
        assertEquals(0, p.entries)
        assertTrue(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    /** 本机开关与远程开关各自独立:local 分流只认 localEnabled,remote 分流只认 enabled。 */
    @Test fun localPermissionIsCheckedIndependentlyFromTheRemoteSwitch() = runTest {
        // 只开本机开关:remote 分流仍拒,local 分流放行
        val localOnlyPort = Port()
        val localOnlyStore = Store().apply { enabled = false; localEnabled = true }
        val d = access(localOnlyPort, localOnlyStore)
        assertEquals("disabled", d.unlock().status)
        assertEquals(0, localOnlyPort.wakes + localOnlyPort.dismisses + localOnlyPort.entries)
        assertEquals("unlocked", d.unlockLocal().status)
        assertEquals(1, localOnlyPort.entries)
        assertFalse(localOnlyStore.attemptBlocked)
        assertFalse(localOnlyStore.localBlocked)
        // 只开远程开关:local 分流拒绝,一次操作都不做
        val remoteOnlyPort = Port()
        val remoteOnlyStore = Store().apply { enabled = true; localEnabled = false }
        assertEquals("disabled", access(remoteOnlyPort, remoteOnlyStore).unlockLocal().status)
        assertEquals(0, remoteOnlyPort.wakes + remoteOnlyPort.dismisses + remoteOnlyPort.reveals + remoteOnlyPort.entries)
        assertNull(remoteOnlyStore.last)
    }

    /** 唤醒途中用户关掉本机开关:每次操作前重读,流程必须在凭据输入前中止。 */
    @Test fun localSwitchOffDuringWakeStopsBeforeLoadingTheCredential() = runTest {
        val s = Store().apply { enabled = false; localEnabled = true }
        val p = Port().apply { wakeHook = { s.localEnabled = false } }
        assertEquals("disabled", access(p, s).unlockLocal().status)
        assertEquals(1, p.wakes)
        assertEquals(0, p.dismisses + p.reveals + p.entries)
        assertNull(s.last)
        assertFalse(s.localBlocked)
    }

    /** 熄屏但本来没安全锁:本机流程唤醒即带到可用,算这次解的(woke || !wasSecure)。 */
    @Test fun localWakeOnAnUnsecuredScreenCountsAsOurUnlock() = runTest {
        val p = Port().apply { current = DeviceState(false, true, false, false, true, true) }
        val s = Store().apply { enabled = false; localEnabled = true; kind = null }
        val result = access(p, s).unlockLocal()
        assertEquals("unlocked", result.status)
        assertTrue(result.performedUnlock)
        assertEquals(0, p.entries)
        assertFalse(s.localBlocked)
    }

    @Test fun wakeIsIdempotentAndDoesNotDismissOrEnter() = runTest {
        val p = Port(); val d = access(p, Store())
        repeat(2) { assertEquals("awake", d.wake().status) }
        assertEquals(1, p.wakes)
        assertEquals(0, p.dismisses + p.entries)
    }

    @Test fun commandSuccessDoesNotMeanTheScreenWoke() = runTest {
        val p = Port().apply { falselyReportsWake = true }
        assertEquals("wake_failed", access(p, Store(), 10, 30).wake().status)
        assertEquals(0, p.entries)
    }

    /** 亮屏请求报失败不等于没亮:有的 ROM 上 wake() 返回 false,屏幕却稍后亮起。成败只按系统状态判。 */
    @Test fun wakeReturnValueIsNotTheScreenState() = runTest {
        fun lateLight() = Port().apply {
            wakeReturns = false; falselyReportsWake = true
            wakeHook = { launch { delay(300); current = current.copy(interactive = true) } }
        }
        assertEquals("awake", access(lateLight(), Store()).wake().status)
        val p = lateLight()
        assertEquals("unlocked", access(p, Store()).unlock().status)
        assertEquals(1, p.entries)
        // 报失败且始终没亮:等满时限再报 wake_failed
        val dark = Port().apply { wakeReturns = false; falselyReportsWake = true }
        val start = testScheduler.currentTime
        assertEquals("wake_failed", access(dark, Store(), 10, 30).unlock().status)
        assertTrue(testScheduler.currentTime - start >= 30)
        assertEquals(0, dark.entries)
    }

    @Test fun swipeLockNeedsNoCredential() = runTest {
        val p = Port().apply { current = current.copy(secure = false) }
        val s = Store().apply { kind = null }
        assertEquals("unlocked", access(p, s).unlock().status)
        assertEquals(0, p.entries)
    }

    /** 回锁义务的依据:只有这次流程真的把手机从熄屏/锁屏带到可用,才标记 performedUnlock。 */
    @Test fun performedUnlockOnlyWhenThisFlowUnlocked() = runTest {
        // 本来就可用:不是这次解的
        val already = Port().apply { current = DeviceState(true, false, false, true, true, true) }
        assertFalse(access(already, Store()).unlock().performedUnlock)
        assertEquals(0, already.wakes + already.dismisses + already.entries)
        // 熄屏唤醒 + 上滑(无安全锁):这次流程带到的
        val swipe = Port().apply { current = DeviceState(false, true, false, false, true, true) }
        assertTrue(access(swipe, Store().apply { kind = null }).unlock().performedUnlock)
        // 亮着但锁屏(滑动锁):这次流程上滑解开的
        val dismissed = Port().apply { current = DeviceState(true, true, false, false, true, true) }
        assertTrue(access(dismissed, Store().apply { kind = null }).unlock().performedUnlock)
        // 输入凭据解开:这次流程解的
        val typed = Port()
        assertTrue(access(typed, Store()).unlock().performedUnlock)
    }

    @Test fun manualUnlockDuringOurFlowIsNotOurUnlock() = runTest {
        // 等凭据页期间用户自己解了:我们没注入,不算这次解的
        val manual = Port().apply {
            readyTarget = false
            targetHook = { current = current.copy(keyguardShowing = false, deviceLocked = false) }
        }
        assertFalse(access(manual, Store(), 10, 30).unlock().performedUnlock)
        // enter 报失败但系统已可用(用户同时解的):也不算这次解的
        val raced = object : DeviceAccessPort {
            private var s = DeviceState(true, true, true, true, true, true)
            override suspend fun state() = s
            override suspend fun wake() = true
            override suspend fun dismiss() = true
            override suspend fun probeCredential(kind: CredentialKind) = CredentialProbe(true, kind)
            override suspend fun enter(credential: DeviceCredential): Boolean {
                s = s.copy(keyguardShowing = false, deviceLocked = false)
                return false
            }
        }
        assertFalse(access(raced, Store()).unlock().performedUnlock)
    }

    @Test fun pinAndPasswordAreWipedAfterVerifiedSuccess() = runTest {
        for (kind in CredentialKind.entries) {
            val p = Port(); val s = Store().apply { this.kind = kind }
            assertEquals("unlocked", access(p, s).unlock().status)
            assertEquals(1, p.entries)
            assertFalse(s.attemptBlocked)
            assertTrue(s.last!!.value.all { it == '\u0000' })
            assertFalse(s.last.toString().contains("123456"))
        }
    }

    @Test fun failedAuthenticationIsLatchedAndNeverRetried() = runTest {
        val p = Port().apply { inputWorks = false }; val s = Store(); val d = access(p, s, 10, 30)
        assertEquals("unlock_failed", d.unlock().status)
        assertEquals("attempt_blocked", d.unlock().status)
        assertEquals(1, p.entries)
        assertTrue(s.attemptBlocked)
    }

    // 按键被系统拒绝(调试安全开关关着,助手缺注入权限):凭据没进锁屏,不留「可能输错」的占位,两条分流都一样;
    // 开关打开后下一次照常输入。普通的输入失败照旧留占位。
    @Test fun refusedKeysReleaseTheAttemptInsteadOfLatchingIt() = runTest {
        for (local in listOf(false, true)) {
            val p = Port().apply { refusesKeys = true }
            val s = Store().apply { localEnabled = true }
            val d = access(p, s, 10, 30)
            suspend fun go() = if (local) d.unlockLocal() else d.unlock()
            assertEquals(DeviceAccess.KEYS_REFUSED, go().status)
            assertFalse(s.attemptBlocked); assertFalse(s.localBlocked)
            assertEquals(DeviceAccess.KEYS_REFUSED, go().status)
            assertEquals(2, p.entries)
            p.refusesKeys = false
            assertEquals("unlocked", go().status)
            assertEquals(3, p.entries)
        }
        // 对照:按键没被拒、只是输入没成(焦点被抢等),照旧留占位、不重试
        val p = Port().apply { refusesKeys = true }
        val s = Store()
        val d = access(object : DeviceAccessPort by p { override suspend fun keysRefused() = false }, s, 10, 30)
        assertEquals("input_failed", d.unlock().status)
        assertTrue(s.attemptBlocked)
        assertEquals("attempt_blocked", d.unlock().status)
        assertEquals(1, p.entries)
    }

    @Test fun unknownTargetAndMissingCredentialNeverEnter() = runTest {
        val p = Port().apply { readyTarget = false }; val s = Store(); val d = access(p, s, 10, 30)
        assertEquals("unsupported_keyguard", d.unlock().status)
        assertFalse(s.attemptBlocked)
        s.kind = null
        assertEquals("credential_required", d.unlock().status)
        assertEquals(0, p.entries)
    }

    /** 最后一轮扫描用完了预算,这期间用户自己解了锁:按收尾时的状态报 unlocked,不报认不出锁屏。 */
    @Test fun unlockDuringTheLastScanIsReportedAsUnlocked() = runTest {
        val p = Port().apply {
            readyTarget = false
            scanDelay = 30
            targetHook = { current = current.copy(keyguardShowing = false, deviceLocked = false) }
        }
        val s = Store()
        assertEquals("unlocked", access(p, s, 10, 30).unlock().status)
        assertEquals(0, p.entries)
    }

    @Test fun unsupportedKeyguardReturnsDiagnosticsWithoutCredentials() = runTest {
        val p = Port().apply {
            readyTarget = false
            diagnostics = listOf("systemui_windows=1", "field[id=com.android.systemui:id/pinEntry,match=none]")
        }
        val s = Store()
        val result = access(p, s, 10, 30).unlock()
        assertEquals("unsupported_keyguard", result.status)
        assertEquals(p.diagnostics, result.keyguardDiagnostics.takeLast(p.diagnostics.size))
        assertEquals(result.keyguardDiagnostics, result.toJson()["keyguard_diagnostics"]?.let { json ->
            (json as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content }
        })
        val wire = result.toJson().toString()
        assertFalse(wire.contains("123456"))
        assertFalse(s.attemptBlocked)
        assertEquals(0, p.entries)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun wrongStoredKindIsReportedWithoutSubmittingOrBlockingTheCredential() = runTest {
        for (stored in CredentialKind.entries) {
            val visible = CredentialKind.entries.single { it != stored }
            val p = Port().apply { visibleKind = visible }
            val s = Store().apply { kind = stored }
            val result = access(p, s, 10, 30).unlock()
            assertEquals("credential_kind_mismatch", result.status)
            assertEquals(stored, result.storedKind)
            assertEquals(visible, result.detectedKind)
            val json = result.toJson()
            assertEquals(kotlinx.serialization.json.JsonPrimitive(stored.name.lowercase()), json["stored_kind"])
            assertEquals(kotlinx.serialization.json.JsonPrimitive(visible.name.lowercase()), json["detected_kind"])
            assertTrue(json["message"].toString().contains("Re-enter"))
            assertFalse(json.toString().contains("123456"))
            assertFalse(json.toString().contains("Test pass!"))
            assertEquals(0, p.entries)
            assertFalse(s.attemptBlocked)
            assertTrue(s.last!!.value.all { it == '\u0000' })
        }
    }

    @Test fun cancellingProbeWipesTheCredentialWithoutStartingAnAttempt() = runTest {
        val p = Port().apply {
            readyTarget = false
            detect = { throw kotlinx.coroutines.CancellationException("cancelled") }
        }
        val s = Store()
        try {
            access(p, s, 10, 30).unlock()
            fail("cancellation must propagate")
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(0, p.entries)
        assertFalse(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun dismissalScanningAndNavigationShareOneMonotonicBudget() = runTest {
        val p = Port().apply {
            readyTarget = false
            dismissDelay = 10
            scanDelay = 6
            revealDelay = 20
        }
        val result = access(p, Store(), 10, 50).unlock()
        assertEquals("unsupported_keyguard", result.status)
        assertEquals(52L, testScheduler.currentTime) // the in-flight swipe finishes, but no more work starts
        assertEquals(2, p.scans)
        assertEquals(0, p.fallbacks + p.entries)
        assertTrue("dismiss[sent=true,elapsed_ms=10,attempts=1]" in result.keyguardDiagnostics)
        assertTrue("reveal_credential[sent=true,elapsed_ms=20,attempts=1]" in result.keyguardDiagnostics)
    }

    @Test fun wakePollingCountsTimeSpentReadingDeviceState() = runTest {
        val p = Port().apply {
            falselyReportsWake = true
            stateDelayAfterWake = 6
        }
        val result = access(p, Store(), pollMs = 4, waitMs = 25).wake()
        assertEquals("wake_failed", result.status)
        assertEquals(3, p.readsAfterWake)
        assertEquals(26L, testScheduler.currentTime)
    }

    @Test fun targetFoundAfterDeadlineDoesNotReserveOrEnter() = runTest {
        val p = Port().apply { scanDelay = 31 }
        val store = Store()
        val result = access(p, store, 10, 30).unlock()
        assertEquals("unsupported_keyguard", result.status)
        assertEquals(0, p.entries + p.reveals)
        assertFalse(store.attemptBlocked)
    }

    @Test fun screenOffKeepsLastInteractiveProbeAndDoesNotReuseItNextAttempt() = runTest {
        val p = Port().apply {
            readyTarget = false
            targetHook = {
                diagnostics = listOf("systemui_windows=$scans")
                if (scans == 2) current = current.copy(interactive = false)
            }
        }
        val d = access(p, Store(), 10, 50)
        val failed = d.unlock()
        assertEquals("unsupported_keyguard", failed.status)
        assertEquals(false, failed.state?.interactive)
        assertEquals(2, p.scans)
        assertTrue("systemui_windows=2" in failed.keyguardDiagnostics)
        assertFalse("keyguard_not_active" in failed.keyguardDiagnostics)
        p.targetHook = { p.diagnostics = listOf("accessibility_unavailable") }
        assertFalse("systemui_windows=2" in d.unlock().keyguardDiagnostics)
    }

    @Test fun screenOffBeforeAnyProbeFallsBackToKeyguardNotActive() = runTest {
        val p = Port().apply {
            readyTarget = false
            targetHook = {
                current = current.copy(interactive = false)
                probeReturnsNull = true
            }
        }
        val store = Store()
        val result = access(p, store, 10, 50).unlock()
        assertEquals("unsupported_keyguard", result.status)
        assertEquals(false, result.state?.interactive)
        assertTrue("keyguard_not_active" in result.keyguardDiagnostics)
        assertEquals(0, p.reveals + p.entries)
        assertFalse(store.attemptBlocked)
    }

    @Test fun nullProbeAfterInteractiveSnapshotKeepsLastDiagnosticsAndSkipsNavigation() = runTest {
        val p = Port().apply {
            readyTarget = false
            targetHook = {
                if (scans == 1) {
                    diagnostics = listOf("systemui_windows=1")
                } else {
                    current = current.copy(interactive = false)
                    probeReturnsNull = true
                }
            }
        }
        val result = access(p, Store(), 10, 50).unlock()
        assertEquals("unsupported_keyguard", result.status)
        assertEquals(2, p.scans)
        assertEquals(0, p.reveals + p.fallbacks + p.entries)
        assertTrue("systemui_windows=1" in result.keyguardDiagnostics)
        assertFalse("keyguard_not_active" in result.keyguardDiagnostics)
    }

    @Test fun typeDetailsAreAbsentFromOrdinaryStateAndWakeResponses() = runTest {
        val d = access(Port(), Store())
        for (r in listOf(d.state(), d.wake())) {
            assertNull(r.storedKind)
            assertNull(r.detectedKind)
            assertTrue(r.keyguardDiagnostics.isEmpty())
            assertFalse(r.toJson().containsKey("stored_kind"))
            assertFalse(r.toJson().containsKey("detected_kind"))
            assertFalse(r.toJson().containsKey("keyguard_diagnostics"))
            assertFalse(r.toJson().containsKey("message"))
        }
    }

    @Test fun recognizedButUnreadyMatchingFieldStillReportsUnsupported() = runTest {
        val p = Port().apply { readyTarget = false; visibleKind = CredentialKind.Pin }
        val s = Store()
        assertEquals("unsupported_keyguard", access(p, s, 10, 30).unlock().status)
        assertEquals(0, p.entries)
        assertFalse(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun secureKeyguardGetsOneGenericRevealBeforeReportingUnsupported() = runTest {
        val p = Port().apply { readyTarget = false }
        val s = Store()
        val d = access(p, s, 10, 30)
        assertEquals("unsupported_keyguard", d.unlock().status)
        assertEquals(1, p.reveals)
        assertEquals(0, p.entries)
        // 下一次明确调用是新的一次解锁流程,可以重新导航;同一次绝不反复滑。
        assertEquals("unsupported_keyguard", d.unlock().status)
        assertEquals(2, p.reveals)
        assertFalse(s.attemptBlocked)
    }

    @Test fun lockscreenPanelCanExposePinBeforeDismissChangesTheWindow() = runTest {
        val p = Port().apply {
            readyTarget = false
            panelReveal = { afterWake, authorized ->
                assertTrue(afterWake)
                assertTrue(authorized())
                readyTarget = true
                true
            }
        }
        assertEquals("unlocked", access(p, Store(), 10, 50).unlock().status)
        assertEquals(0, p.dismisses + p.reveals + p.fallbacks)
        assertEquals(1, p.entries)
    }

    @Test fun lockscreenPanelActionAloneDoesNotReserveOrSendCredentials() = runTest {
        val p = Port().apply {
            readyTarget = false
            panelReveal = { _, _ -> true }
        }
        val store = Store()
        val result = access(p, store, 10, 50).unlock()
        assertEquals("unsupported_keyguard", result.status)
        assertEquals(0, p.entries)
        assertFalse(store.attemptBlocked)
        assertTrue("reveal_credential_from_lockscreen[sent=true,elapsed_ms=0,attempts=2]" in result.keyguardDiagnostics)
    }

    // 面板动作「发出去了」但凭据页没出来(厂商改了锁屏):开头跳过的 dismiss 要补上,不能就此卡住。
    @Test fun panelActionThatRevealsNothingStillGetsTheSkippedDismiss() = runTest {
        val p = Port().apply {
            readyTarget = false
            panelReveal = { _, _ -> true }
            dismissHook = { readyTarget = true }
        }
        val result = access(p, Store(), 10, 50).unlock()
        assertEquals("unlocked", result.status)
        assertEquals(1, p.dismisses)
        assertEquals(0, p.reveals + p.fallbacks)
        assertEquals(1, p.entries)
    }

    // 用户自己调出了密码页:不做面板动作、不 dismiss、不滑不点,直接认框输入。
    @Test fun credentialPageAlreadyShowingIsTypedWithoutAnyNavigation() = runTest {
        val p = Port().apply {
            current = current.copy(interactive = true)
            showing = true
        }
        assertEquals("unlocked", access(p, Store(), 10, 50).unlock().status)
        assertEquals(0, p.panels + p.dismisses + p.reveals + p.fallbacks)
        assertEquals(1, p.entries)
        // 认出了但没就绪(焦点、类型):照样不导航,报原因,不把用户调出的页切走
        val unready = Port().apply {
            current = current.copy(interactive = true)
            showing = true
            readyTarget = false
        }
        assertEquals("unsupported_keyguard", access(unready, Store(), 10, 50).unlock().status)
        assertEquals(0, unready.panels + unready.dismisses + unready.reveals + unready.fallbacks + unready.entries)
    }

    // dismiss 换成了只等指纹的页:先试不经触摸注入的面板动作(AOSP 直接拉出密码页),它奏效就不再上滑或点击。
    @Test fun fingerprintOnlyPageAfterDismissGetsThePanelActionBeforeAnyTouch() = runTest {
        val p = Port().apply {
            readyTarget = false
            panelReveal = { afterWake, _ ->
                if (afterWake) false else { readyTarget = true; true }
            }
        }
        val result = access(p, Store(), 10, 50).unlock()
        assertEquals("unlocked", result.status)
        assertEquals(1, p.dismisses)
        assertEquals(2, p.panels)
        assertEquals(0, p.reveals + p.fallbacks)
    }

    // 定向触摸被拒(锁屏把触摸同步给动态壁纸)时上滑没发出去:当场换下一步,不白等一个周期。
    @Test fun navigationStepThatWasNotSentMovesOnToTheNextStepAtOnce() = runTest {
        val p = Port().apply {
            readyTarget = false
            revealSent = false
            targetHook = { if (fallbacks > 0) readyTarget = true }
        }
        val result = access(p, Store(), 10, 30).unlock()
        assertEquals("unlocked", result.status)
        assertEquals(1, p.reveals)
        assertEquals(1, p.fallbacks)
        assertEquals(1, p.entries)
    }

    @Test fun unavailableLockscreenPanelFallsBackToDismiss() = runTest {
        val p = Port().apply {
            current = current.copy(interactive = true)
            panelReveal = { afterWake, authorized ->
                assertFalse(afterWake)
                assertTrue(authorized())
                false
            }
        }
        assertEquals("unlocked", access(p, Store()).unlock().status)
        assertEquals(1, p.dismisses)
    }

    @Test fun revocationWhileWaitingForLockscreenPanelPreventsFallbackAndInput() = runTest {
        var enabled = true
        val p = Port().apply {
            panelReveal = { _, authorized ->
                delay(10)
                enabled = false
                assertFalse(authorized())
                false
            }
        }
        val store = Store()
        assertEquals("disabled", access(p, store).unlock { enabled }.status)
        assertEquals(0, p.dismisses + p.entries)
        assertNull(store.last)
    }

    @Test fun revealCanExposeTheAlreadyStoredCredentialKind() = runTest {
        val p = Port().apply {
            readyTarget = false
            targetHook = { if (reveals > 0) readyTarget = true }
        }
        val s = Store()
        assertEquals("unlocked", access(p, s, 10, 50).unlock().status)
        assertEquals(1, p.reveals)
        assertEquals(1, p.entries)
        assertFalse(s.attemptBlocked)
    }

    @Test fun biometricFirstPageGetsOneSwipeThenOneFallbackTapBeforeUnsupported() = runTest {
        val p = Port().apply { readyTarget = false }
        val s = Store()
        assertEquals("unsupported_keyguard", access(p, s, 10, 30).unlock().status)
        assertEquals(1, p.reveals)
        assertEquals(1, p.fallbacks)
        assertEquals(0, p.entries)
        assertFalse(s.attemptBlocked)
    }

    @Test fun fallbackTapCanExposeTheCredentialKind() = runTest {
        val p = Port().apply {
            readyTarget = false
            targetHook = { if (fallbacks > 0) readyTarget = true }
        }
        val s = Store()
        assertEquals("unlocked", access(p, s, 10, 50).unlock().status)
        assertEquals(1, p.reveals)
        assertEquals(1, p.fallbacks)
        assertEquals(1, p.entries)
        assertFalse(s.attemptBlocked)
    }

    @Test fun readyKeyguardIsNotSwipedOrTapped() = runTest {
        val p = Port()
        assertEquals("unlocked", access(p, Store(), 10, 30).unlock().status)
        assertEquals(0, p.reveals)
        assertEquals(0, p.fallbacks)
        assertEquals(1, p.entries)
    }

    @Test fun readyOrManuallyUnlockedKeyguardIsNotNeedlesslySwiped() = runTest {
        val ready = Port()
        assertEquals("unlocked", access(ready, Store(), 10, 30).unlock().status)
        assertEquals(0, ready.reveals)
        val manual = Port().apply {
            readyTarget = false
            targetHook = { current = current.copy(keyguardShowing = false, deviceLocked = false) }
        }
        assertEquals("unlocked", access(manual, Store(), 10, 30).unlock().status)
        assertEquals(0, manual.reveals)
        assertEquals(0, manual.entries)
    }

    @Test fun concurrentRequestsSubmitTheCredentialOnlyOnce() = runTest {
        val p = Port(); val d = access(p, Store())
        val a = async { d.unlock() }; val b = async { d.unlock() }
        assertEquals("unlocked", a.await().status)
        assertEquals("unlocked", b.await().status)
        assertEquals(1, p.entries)
    }

    @Test fun manualUnlockWhileWaitingForTheCredentialPageDoesNotType() = runTest {
        val p = Port().apply {
            readyTarget = false
            targetHook = { current = current.copy(keyguardShowing = false, deviceLocked = false) }
        }
        val s = Store()
        assertEquals("unlocked", access(p, s, 10, 30).unlock().status)
        assertEquals(0, p.entries)
        assertFalse(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun disablingWhileWaitingForTheCredentialPageStopsBeforeInput() = runTest {
        val s = Store(); val p = Port().apply { readyTarget = false; targetHook = { s.enabled = false } }
        assertEquals("disabled", access(p, s, 10, 30).unlock().status)
        assertEquals(0, p.entries)
        assertFalse(s.attemptBlocked)
    }

    @Test fun cancellationAfterStartingInputKeepsTheLatchAndWipesTheCredential() = runTest {
        val p = Port().apply { suspendInput = true }; val s = Store(); val d = access(p, s)
        val job = launch { d.unlock() }
        runCurrent()
        assertEquals(1, p.entries)
        job.cancel(); job.join()
        assertTrue(s.attemptBlocked)
        assertTrue(s.last!!.value.all { it == '\u0000' })
    }

    @Test fun localUnlockRetriesDismissOnceRightAfterWake() = runTest {
        var dismissAttempts = 0
        val p = object : DeviceAccessPort {
            var stateNow = DeviceState(interactive = false, keyguardShowing = true, deviceLocked = false, secure = false, helperAvailable = true, userUnlocked = true)
            override suspend fun state() = stateNow
            override suspend fun wake(): Boolean { stateNow = stateNow.copy(interactive = true); return true }
            override suspend fun dismiss(): Boolean {
                dismissAttempts++
                if (dismissAttempts == 1) return false
                stateNow = stateNow.copy(keyguardShowing = false)
                return true
            }
            override suspend fun probeCredential(kind: CredentialKind) = CredentialProbe(false)
            override suspend fun enter(credential: DeviceCredential) = false
        }
        val s = Store().apply { localEnabled = true }
        val res = access(p, s, pollMs = 10, waitMs = 100).unlockLocal()
        assertEquals("unlocked", res.status)
        assertTrue(res.performedUnlock)
        assertEquals(2, dismissAttempts)
    }

    private class FlakyDismissPort(var failures: Int, interactive: Boolean) : DeviceAccessPort {
        var dismissAttempts = 0
        var stateNow = DeviceState(interactive = interactive, keyguardShowing = true, deviceLocked = false, secure = false, helperAvailable = true, userUnlocked = true)
        override suspend fun state() = stateNow
        override suspend fun wake(): Boolean { stateNow = stateNow.copy(interactive = true); return true }
        override suspend fun dismiss(): Boolean {
            dismissAttempts++
            if (dismissAttempts <= failures) return false
            stateNow = stateNow.copy(keyguardShowing = false)
            return true
        }
        override suspend fun probeCredential(kind: CredentialKind) = CredentialProbe(false)
        override suspend fun enter(credential: DeviceCredential) = false
    }

    @Test fun dismissRetryAfterWakeIsBoundedByTheWaitWindow() = runTest {
        val p = FlakyDismissPort(failures = Int.MAX_VALUE, interactive = false)
        val res = access(p, Store().apply { localEnabled = true }, pollMs = 10, waitMs = 50).unlockLocal()
        assertEquals("dismiss_failed", res.status)
        assertEquals(5, p.dismissAttempts)
    }

    @Test fun dismissIsNotRetriedWhenTheScreenWasAlreadyOn() = runTest {
        val p = FlakyDismissPort(failures = 1, interactive = true)
        val res = access(p, Store().apply { localEnabled = true }, pollMs = 10, waitMs = 100).unlockLocal()
        assertEquals("dismiss_failed", res.status)
        assertEquals(1, p.dismissAttempts)
    }

    @Test fun dismissRetryStopsAsSoonAsAuthorizationIsRevoked() = runTest {
        val p = FlakyDismissPort(failures = Int.MAX_VALUE, interactive = false)
        val access = access(p, Store().apply { localEnabled = true }, pollMs = 10, waitMs = 1_000)
        val res = access.unlockLocal { p.dismissAttempts < 2 }
        assertEquals("disabled", res.status)
        assertEquals(2, p.dismissAttempts)
    }
}
