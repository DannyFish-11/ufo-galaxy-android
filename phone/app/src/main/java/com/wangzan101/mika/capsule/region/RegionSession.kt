package com.wangzan101.mika.capsule.region

import kotlinx.coroutines.Job

/**
 * 正在进行的一次框选:跑着它的协程和铺在屏上的冻结帧窗口。冻结帧直接开在浮层宿主上,不归胶囊的几个窗口管,
 * 所以胶囊收起、拆掉(锁屏、熄屏、全屏 App、Mika 到前台、关胶囊、服务换了)时要由 [end] 一起关掉:
 * 取消协程走框选自己的收尾(恢复藏起的浮层、复位截屏标记),再关掉冻结帧。
 */
internal class RegionSession {
    private var job: Job? = null
    private var close: (() -> Unit)? = null

    /** 框选开始:记下跑着它的协程。 */
    fun begin(job: Job) {
        this.job = job
        close = null
    }

    /** 冻结帧窗口开出来了:记下怎么关它。 */
    fun attach(close: () -> Unit) {
        this.close = close
    }

    /** 这次框选自己结束了(完成、取消或被 [end] 取消)。 */
    fun finished(job: Job) {
        if (this.job !== job) return
        this.job = null
        close = null
    }

    /** 胶囊收起或拆掉:取消还在进行的框选,关掉冻结帧。没有框选时什么都不做。 */
    fun end() {
        val j = job
        val c = close
        job = null
        close = null
        j?.cancel()
        c?.invoke()
    }
}
