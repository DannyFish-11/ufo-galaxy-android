package com.wangzan101.mika.task

import android.content.Context
import android.os.PowerManager
import com.wangzan101.mika.core.agent.TaskState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

interface WakeLockPort {
    fun acquire()
    fun release()
}

/**
 * 任务在跑时屏幕不熄灭:持有屏幕 wake lock,不改任何系统设置、不改亮度。
 * 熄屏后系统会丢弃注入的触摸并随后上锁,所以 Agent 干活期间不能让屏幕自动熄灭;
 * 但用户没在操作时屏幕不必全亮,到了系统的超时照常变暗(见 [ScreenWakeLock])。
 *
 * 只在 Running(含等另一个任务用完某个 App)和排在别的任务后面等虚拟屏时持有。等待接管/回答/继续/解锁时屏幕不需要为 Agent 亮着,
 * 再保持 [GRACE_MS](用户多半正要处理,别让屏幕在他眼前熄掉)后释放,任务继续跑时重新持有。
 * 结束、失败、取消立即释放。锁随进程走:Mika 异常退出时系统自动收回,不需要持久化恢复。
 * 用户按电源键照样能熄屏(没带 ACQUIRE_CAUSES_WAKEUP),这时 gate 会让任务等待解锁。
 *
 * 任务的 CPU 锁([CpuWakeLock])用同一套规则,只是 keepThroughEnd:从开跑一直撑到任务收尾(结果送达、账本记好),
 * 等你处理时同样过了宽限就放开,不让一个等回答的任务整晚撑着 CPU。
 */
class KeepAwake(
    private val lock: WakeLockPort,
    private val scope: CoroutineScope,
    /** 到了终态(和开跑前的 Idle)也接着持有、直到 [close]:CPU 锁要撑到结果送达、定时账本记好;屏幕锁不用。 */
    private val keepThroughEnd: Boolean = false,
) {
    private var held = false
    private var pendingRelease: Job? = null
    private var closed = false

    @Synchronized
    fun onState(state: TaskState) {
        if (closed) return
        when (state) {
            is TaskState.Running -> hold()
            // 排在别的任务后面等虚拟屏:还在干活、不用你处理,照样持有;
            // 宽限后放开的话,那个任务一结束、放开它那份,屏幕就可能当场熄掉,接着建屏开干时只能等解锁。
            // 等手机座位不算:等多久没准(占座的可能正等你回话),不替别的任务撑着屏幕;拿到座位后熄屏走正常的解锁
            is TaskState.Held -> if (state.reason.queued) hold() else releaseLater()
            TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> if (keepThroughEnd) hold() else release()
            else -> releaseLater()
        }
    }

    private fun hold() {
        pendingRelease?.cancel()
        pendingRelease = null
        if (!held) {
            lock.acquire()
            held = true
        }
    }

    private fun releaseLater() {
        if (held && pendingRelease == null) {
            pendingRelease = scope.launch {
                delay(GRACE_MS)
                synchronized(this@KeepAwake) {
                    // delay 已返回时取消协程不能阻止它进入同步块，只允许当前计时器放锁。
                    if (pendingRelease !== coroutineContext[Job]) return@synchronized
                    pendingRelease = null
                    release()
                }
            }
        }
    }

    @Synchronized
    fun release() {
        pendingRelease?.cancel()
        pendingRelease = null
        if (held) {
            lock.release()
            held = false
        }
    }

    /** 任务结束:释放并忽略之后到达的任何状态(旁路协程里迟到的发布不能重新拿锁)。 */
    @Synchronized
    fun close() {
        closed = true
        release()
    }

    companion object {
        const val GRACE_MS = 30_000L
    }
}

/**
 * 几个任务共用一把屏幕锁:每个任务拿一份 [lease],第一份持有时获取、最后一份放开时释放。
 * 每份自己记着拿没拿,重复获取或释放不会多算。
 */
class SharedWakeLock(private val lock: WakeLockPort) {
    private var count = 0

    fun lease(): WakeLockPort = object : WakeLockPort {
        private var held = false

        override fun acquire() {
            synchronized(this@SharedWakeLock) {
                if (held) return
                // Publish ownership only after acquisition succeeds.
                if (count == 0) lock.acquire()
                count++
                held = true
            }
        }

        override fun release() {
            synchronized(this@SharedWakeLock) {
                if (!held) return
                held = false
                if (--count == 0) lock.release()
            }
        }
    }
}

/**
 * 屏幕锁用 SCREEN_DIM_WAKE_LOCK:屏幕保持开着,用户一段时间没碰手机时由系统照常调暗,
 * 用户一碰又回到原来的亮度。不改系统亮度,也不调亮。调暗时屏幕仍是开着、可交互的状态,
 * 注入的触摸照样送达;Agent 操作的是另一块虚拟显示屏,那边的输入也不受主屏明暗影响。
 * 这类锁已标为弃用(推荐窗口的 FLAG_KEEP_SCREEN_ON),但 Mika 在后台跑任务时没有自己的窗口,
 * 而前台服务持有的这类锁仍然有效。
 */
class ScreenWakeLock(context: Context) : WakeLockPort {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(LEVEL, "Galaxy:task")
        .apply { setReferenceCounted(false) }

    override fun acquire() = lock.acquire(MAX_HOLD_MS)
    override fun release() { if (lock.isHeld) lock.release() }

    companion object {
        /** 保持亮屏但允许系统按超时调暗。 */
        @Suppress("DEPRECATION")
        const val LEVEL = PowerManager.SCREEN_DIM_WAKE_LOCK

        /** 兜底上限,防止哪条路径漏了释放;正常由任务状态释放。 */
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 * CPU 唤醒锁(PARTIAL_WAKE_LOCK):熄屏、Doze 里也让任务的网络与推理接着走,不点亮屏幕。
 * 和屏幕锁一样由 [SharedWakeLock] 分成每个任务各持一份、按任务状态拿放(见 [KeepAwake] 的 keepThroughEnd);
 * [MAX_HOLD_MS] 只是漏了释放时的兜底。
 */
class CpuWakeLock(context: Context, tag: String) : WakeLockPort {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    override fun acquire() = lock.acquire(MAX_HOLD_MS)
    override fun release() { if (lock.isHeld) lock.release() }

    companion object {
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 * 定时派发到任务服务接手之间的 CPU 唤醒。闹钟广播结束后系统就不再替 App 撑着 CPU,
 * 而前台服务的 onStartCommand、任务拿到自己那份 CPU 锁都在这之后:派发方([TaskService.startTrigger])先拿上,
 * 服务处理完这次启动(开跑、排队或因退出不开)就放开;服务没起来时到 [HANDOFF_MS] 自动放开。
 * 只有这一个派发窗口要撑,所以整个进程一把、不计数:连着来两次就把期限往后推。
 */
internal object TriggerHandoffWake {
    private var lock: PowerManager.WakeLock? = null

    @Synchronized fun hold(context: Context) {
        val l = lock ?: context.applicationContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Galaxy:trigger-handoff")
            .apply { setReferenceCounted(false) }.also { lock = it }
        l.acquire(HANDOFF_MS)
    }

    @Synchronized fun release() { lock?.takeIf { it.isHeld }?.release() }

    const val HANDOFF_MS = 60_000L
}
