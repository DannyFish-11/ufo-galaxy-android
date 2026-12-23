package com.wangzan101.mika.cap.phone.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import com.wangzan101.mika.shell.ShellProbeActivity
import com.wangzan101.mika.cap.phone.a11y.DeviceSupport
import com.wangzan101.mika.core.tool.LinkPolicy

/** 探针页发来的一条记录。 */
data class ProbeEvent(
    val kind: String,
    val display: Int,
    val task: Int,
    val pid: Int,
    val action: Int,
    val x: Int,
    val y: Int,
    val keyCode: Int,
)

/** 在 Mika 进程里收 [ShellProbeActivity] 的广播。用完 close。 */
class ShellProbe(private val context: Context) : AutoCloseable {
    private val events = CopyOnWriteArrayList<ProbeEvent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            events += ProbeEvent(
                kind = i.getStringExtra(KIND).orEmpty(),
                display = i.getIntExtra(DISPLAY, -1),
                task = i.getIntExtra(TASK, -1),
                pid = i.getIntExtra(PID, -1),
                action = i.getIntExtra(ACTION, -1),
                x = i.getIntExtra(X, -1),
                y = i.getIntExtra(Y, -1),
                keyCode = i.getIntExtra(KEY_CODE, -1),
            )
        }
    }

    init {
        val filter = IntentFilter(BROADCAST)
        // shell 进程发来的广播,要对外可收
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun all(): List<ProbeEvent> = events.toList()

    /** 等到最近一条满足条件的记录;超时返回 null。 */
    fun await(timeoutMs: Long = 10_000, match: (ProbeEvent) -> Boolean): ProbeEvent? {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            events.lastOrNull(match)?.let { return it }
            if (System.currentTimeMillis() >= end) return null
            Thread.sleep(50)
        }
    }

    fun clear() = events.clear()

    override fun close() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    companion object {
        const val BROADCAST = ShellProbeActivity.BROADCAST
        val COMPONENT get() = "${DeviceSupport.TEST_PACKAGE}/com.wangzan101.mika.shell.ShellProbeActivity"
        /**
         * 探针页接的链接(清单里只认协议)。并排装着的另一份测试包(`-PdevInstall` 的 .dev.test)也接,
         * 不指定 App 时外壳拿到两个候选,系统弹出「用哪一个」,探针页起不来:要打开它就带上 [DeviceSupport.TEST_PACKAGE]。
         */
        const val LINK = "mika-parity://probe"

        /**
         * 外壳该拒绝的链接:[LinkPolicy] 拦的每种协议各一条,加上没指定 App 的网页链接。
         * 以 [LinkPolicy] 为准生成,不在测试里另写一份;电话、短信这类通信链接是放行的,不在其中。
         */
        val REFUSED_LINKS: List<String> get() =
            LinkPolicy.BLOCKED_SCHEMES.sorted().map { "$it:mika-refused" } + "https://example.com/"

        const val RESUMED = ShellProbeActivity.RESUMED
        const val FOCUSED = ShellProbeActivity.FOCUSED
        const val TOUCH = ShellProbeActivity.TOUCH
        const val KEY = ShellProbeActivity.KEY

        private const val KIND = ShellProbeActivity.KIND
        private const val DISPLAY = ShellProbeActivity.DISPLAY
        private const val TASK = ShellProbeActivity.TASK
        private const val PID = ShellProbeActivity.PID
        private const val ACTION = ShellProbeActivity.ACTION
        private const val X = ShellProbeActivity.X
        private const val Y = ShellProbeActivity.Y
        private const val KEY_CODE = ShellProbeActivity.KEY_CODE
    }
}
