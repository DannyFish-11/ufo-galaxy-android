package com.wangzan101.mika.about

import android.content.Context

/**
 * 「求 Star」弹窗在本机的记录:有没有点过 Star、上次在哪个版本提示过。
 * 只在升级时弹;第一次全新安装不弹。点过 Star 以后再也不弹。
 */
class StarPromptState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun starred(): Boolean = prefs.getBoolean(STARRED, false)

    fun markStarred() { prefs.edit().putBoolean(STARRED, true).apply() }

    /** 上次提示(或第一次装上时记下)的版本号;0 表示记录还不存在。 */
    fun lastVersion(): Int = prefs.getInt(LAST_VERSION, 0)

    fun markShown(version: Int) { prefs.edit().putInt(LAST_VERSION, version).apply() }

    private companion object {
        const val PREFS = "star_prompt"
        const val STARRED = "starred"
        const val LAST_VERSION = "last_version"
    }
}

/** 要不要弹(纯函数,便于测试)。[existingUser] 是「老用户」判据:已经配过主模型。 */
object StarPromptPolicy {
    fun shouldShow(starred: Boolean, lastVersion: Int, currentVersion: Int, existingUser: Boolean): Boolean {
        if (starred) return false
        if (lastVersion == 0) return existingUser // 老用户第一次装上这功能当作升级,弹;全新安装不弹
        return currentVersion > lastVersion
    }
}
