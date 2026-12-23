package com.wangzan101.mika.cap.phone.skydive

import android.content.Context

/** 实时操控里最近在虚拟屏上打开过的 App(包名,新的在前,最多 [MAX] 个),桌面页最上面一行用它,不用另要权限。 */
internal object SkydiveRecents {
    private const val PREFS = "skydive_recents"
    private const val KEY = "packages"
    const val MAX = 8

    fun list(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty().split(',').filter { it.isNotBlank() }

    @Synchronized
    fun add(context: Context, pkg: String) {
        val next = (listOf(pkg) + list(context).filter { it != pkg }).take(MAX)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, next.joinToString(",")).apply()
    }
}
