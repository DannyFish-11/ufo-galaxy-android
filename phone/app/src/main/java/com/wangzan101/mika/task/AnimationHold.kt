package com.wangzan101.mika.task

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import com.wangzan101.mika.shell.IMikaShell

/** 读写系统的一项全局设置;值为 null 表示没设过这一项(写 null 就是删掉它)。 */
interface GlobalSettingPort {
    fun read(key: String): String?
    fun write(key: String, value: String?): Boolean
}

/**
 * 有 WRITE_SECURE_SETTINGS(内置助手授过)时在本进程里直接读写,不靠助手活着;没有时经助手跑 `settings` 命令。
 * 助手也没有就读写不了,返回 null / false。
 */
class GlobalSettings(private val context: Context, private val shell: () -> IMikaShell?) : GlobalSettingPort {
    private val direct get() = context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    override fun read(key: String): String? =
        runCatching { Settings.Global.getString(context.contentResolver, key) }.getOrNull()

    override fun write(key: String, value: String?): Boolean {
        if (direct) {
            val ok = runCatching { Settings.Global.putString(context.contentResolver, key, value) }.getOrDefault(false)
            if (ok) return true
        }
        val s = shell() ?: return false
        require(key.all { it.isLetterOrDigit() || it == '_' }) { "bad key: $key" }
        val cmd = if (value == null) "settings delete global $key" else {
            require(value.all { it.isDigit() || it == '.' }) { "bad value: $value" }
            "settings put global $key $value"
        }
        return runCatching { s.runCommand(cmd).getInt("exitCode", -1) == 0 }.getOrDefault(false)
    }
}

/**
 * 旧版本任务期间把系统动画(窗口、过渡、动画时长)关成 0,改之前把原值写进 [store];现在任务不再关动画,
 * 这里只剩还原一侧:按记录把上一版本关掉、还没还原的动画写回去(进程被杀、助手断开时留下的)。
 */
class AnimationHold(private val port: GlobalSettingPort, private val store: MarkerStore) {
    /** 按记录还原;还原不了的留在记录里下次再试。没有记录视为已还原。 */
    @Synchronized
    fun restore(): Boolean {
        val saved = store.load() ?: return true
        // 用户在任务期间自己改过(不再是 0)的不动
        val left = saved.filterNot { (key, value) -> !port.read(key).isOff() || port.write(key, value) }
        if (left.isEmpty()) store.clear() else store.save(left)
        return left.isEmpty()
    }

    val holding: Boolean get() = store.load() != null

    companion object {
        private fun String?.isOff() = this?.toFloatOrNull() == 0f
    }
}
