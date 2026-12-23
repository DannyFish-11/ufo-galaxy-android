package com.wangzan101.mika.cap.phone.shell

import java.lang.reflect.Method

/**
 * 让 Mika 的虚拟屏一直亮着。带 OWN_DISPLAY_GROUP 建的屏(安卓 13 起的可信屏)自成一个显示组,有自己的息屏计时;
 * 注入的输入不算用户操作,放着不管,到了息屏时间这组屏就睡了:画面不再合成、截图不变、点按没反应。
 * 屏在的时候每 [PERIOD_MS] 替它报一次用户操作(比系统允许的最短息屏时间短得多),屏放掉就停。
 * [poke] 报不了(系统没有按屏报的接口)时不再试,屏照常用。
 *
 * 锁屏、主屏灭时系统会把这组也放睡,报用户操作叫不醒它,注入的触摸被丢掉(#1058)。主屏灭着时:
 * 每轮先按屏号只唤醒这一组([wake],见 [DisplayWake];组醒着时系统什么都不做),往这块屏注入、启动之前也先
 * [beforeUse]:主屏灭了以后第一次用时唤醒并等它缓过来 [SETTLE_MS]。主屏一直黑着。
 * 系统没有按屏号唤醒的接口时 [wake] 返回 false,维持原样,不改用会点亮主屏的全局唤醒。
 */
internal class DisplayAwake(
    /** 替这块屏报一次用户操作;报不了返回 false。 */
    private val poke: (Int) -> Boolean,
    /** 马上跑一次、之后每隔 [PERIOD_MS] 跑一次;返回停下它的办法。 */
    private val repeat: (Runnable) -> () -> Unit,
    /** 只唤醒这块屏所在的组;没有这条路返回 false。 */
    private val wake: (Int) -> Boolean = { false },
    /** 主屏(DEFAULT_DISPLAY)是否亮着,见 [com.wangzan101.mika.device.MainScreen]。 */
    private val mainOn: () -> Boolean = { true },
    private val now: () -> Long = { 0L },
    private val pause: (Long) -> Unit = {},
) {
    private val running = HashMap<Int, () -> Unit>()
    /** 主屏灭了以后各屏头一次被唤醒的时刻;主屏亮了就清掉。和 [running] 同一把锁。 */
    private val woken = HashMap<Int, Long>()
    @Volatile private var unavailable = false

    fun start(displayId: Int) {
        if (unavailable) return
        val cancel = repeat(Runnable {
            if (!mainOn()) wakeGroup(displayId) else synchronized(running) { woken.clear() }
            if (!poke(displayId)) giveUp()
        })
        synchronized(running) { running.put(displayId, cancel) }?.invoke()
        // 第一次就报不了时 giveUp 可能早于登记跑完:补停一次
        if (unavailable) stopAll()
    }

    /** 往 [displayId] 注入输入、启动 App 之前调。不是这里在保活的屏(主屏、别人的屏、没自成一组的屏)什么都不做。 */
    fun beforeUse(displayId: Int) {
        if (displayId <= DEFAULT_DISPLAY || synchronized(running) { displayId !in running }) return
        if (mainOn()) { synchronized(running) { woken.clear() }; return }
        val at = synchronized(running) { woken[displayId] } ?: (if (wakeGroup(displayId)) now() else return)
        val left = at + SETTLE_MS - now()
        if (left > 0) pause(left)
    }

    private fun wakeGroup(displayId: Int): Boolean {
        if (!wake(displayId)) return false
        val t = now()
        synchronized(running) { if (displayId in running) woken.putIfAbsent(displayId, t) }
        return true
    }

    fun stop(displayId: Int) {
        synchronized(running) { woken.remove(displayId); running.remove(displayId) }?.invoke()
    }

    fun stopAll() {
        synchronized(running) { woken.clear(); running.values.toList().also { running.clear() } }.forEach { it() }
    }

    private fun giveUp() {
        unavailable = true
        stopAll()
    }

    companion object {
        const val PERIOD_MS = 4_000L
        /** 唤醒后等这组屏恢复接收输入的时间(issue 实测 300–450 ms)。 */
        const val SETTLE_MS = 500L
        private const val DEFAULT_DISPLAY = 0
        // PowerManager.USER_ACTIVITY_EVENT_TOUCH
        const val EVENT_TOUCH = 2
        // Display.DEFAULT_DISPLAY_GROUP(隐藏常量)
        private const val DEFAULT_DISPLAY_GROUP = 0

        /**
         * 要不要替这块屏报:只有它真的自成一组时才报。报到默认组(用户主屏所在的组)会让用户的主屏也一直不灭。
         * [groupId] 读不到为 null,这时按建屏时带没带 [ownGroupFlag] 算。
         */
        fun needed(flags: Int, ownGroupFlag: Int, groupId: Int?): Boolean =
            flags and ownGroupFlag != 0 && groupId != DEFAULT_DISPLAY_GROUP

        /**
         * IPowerManager 里按屏报用户操作的那个重载 `userActivity(int displayId, long time, int event, int flags)`(安卓 12 起);
         * 只有不带屏号的老重载时为 null:它报给默认组,会让用户的主屏不灭,不用。
         */
        fun userActivityMethod(cls: Class<*>): Method? = cls.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(PER_DISPLAY)
        }

        private val PER_DISPLAY = arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    }
}
