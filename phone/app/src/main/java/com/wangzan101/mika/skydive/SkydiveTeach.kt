package com.wangzan101.mika.skydive

import android.content.Context

/** 「点中间暂停」只教前 [TIMES] 次:每进一次实时操控页用掉一次。 */
internal object SkydiveTeach {
    private const val PREFS = "skydive_ui"
    private const val KEY = "teach_pause_left"
    const val TIMES = 3

    /** 这次还教不教;教的话用掉一次。 */
    fun take(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val left = prefs.getInt(KEY, TIMES)
        if (left <= 0) return false
        prefs.edit().putInt(KEY, left - 1).apply()
        return true
    }
}
