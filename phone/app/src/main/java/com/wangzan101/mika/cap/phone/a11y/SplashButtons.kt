package com.wangzan101.mika.cap.phone.a11y

import android.content.Context
import com.wangzan101.mika.core.screen.uistate.SplashMemory
import java.util.concurrent.ConcurrentHashMap

/**
 * 这台手机上记住的各 App 开屏「跳过」按钮 id(见 [SplashMemory]),存在本机的一个小 SharedPreferences 里,
 * 键是包名,值是换行分隔的 id。Mika 的屏和用户自己的屏共用一份;读过的留在内存里,打开 App 时不碰磁盘。
 */
internal class SplashButtons private constructor(context: Context) : SplashMemory {
    private val prefs = context.getSharedPreferences("splash_buttons", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, List<String>>()

    override fun ids(pkg: String): List<String> = cache.getOrPut(pkg) {
        prefs.getString(pkg, null)?.split('\n')?.filter(String::isNotBlank).orEmpty()
    }

    override fun remember(pkg: String, id: String) {
        val now = (listOf(id) + ids(pkg)).distinct().take(MAX_IDS)
        if (now == ids(pkg)) return
        cache[pkg] = now
        prefs.edit().putString(pkg, now.joinToString("\n")).apply()
    }

    companion object {
        /** 每个 App 最多记几个:同一个 App 轮着用几家广告 SDK,按钮 id 各不相同;记多了每轮要多查几次。 */
        const val MAX_IDS = 3

        @Volatile private var instance: SplashButtons? = null
        fun of(context: Context): SplashButtons =
            instance ?: synchronized(this) { instance ?: SplashButtons(context.applicationContext).also { instance = it } }
    }
}
