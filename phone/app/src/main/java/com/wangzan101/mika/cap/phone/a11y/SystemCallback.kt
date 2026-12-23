package com.wangzan101.mika.cap.phone.a11y

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 等系统的一次回调,最多等 [timeoutMs]:回调到了交出它给的值;过了时限还没到就不再等,返回 null。
 * 系统的通知不保证一定到(手势下发后服务被重新绑定、目标那块虚拟屏没了),没有这道上限调用方会一直挂在这一步。
 * [start] 负责发起;它拿到的 [complete] 返回 false 表示已经不等了(过了时限,或协程被取消),调用方据此收拾迟到的结果。
 * 协程被取消时照常以取消结束,不等到时限。纯逻辑,不碰安卓类,测试里用虚拟时钟。
 */
internal suspend fun <T> awaitSystemCallback(timeoutMs: Long, start: (complete: (T) -> Boolean) -> Unit): T? =
    withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            start { value ->
                if (cont.isActive) {
                    cont.resume(value)
                    true
                } else {
                    false
                }
            }
        }
    }

/** 系统本来就该回话的时刻之外多留的余量:通知跑在服务的主线程上,界面卡顿时会拖后。 */
internal const val SYSTEM_CALLBACK_GRACE_MS = 5_000L

/** 等手势结果要等过整段手势:各笔里(起始偏移 + 时长)最晚结束的那一笔,再加 [SYSTEM_CALLBACK_GRACE_MS]。 */
internal fun gestureResultWaitMs(strokes: List<Pair<Long, Long>>): Long =
    (strokes.maxOfOrNull { (startAt, duration) -> startAt + duration } ?: 0L) + SYSTEM_CALLBACK_GRACE_MS
