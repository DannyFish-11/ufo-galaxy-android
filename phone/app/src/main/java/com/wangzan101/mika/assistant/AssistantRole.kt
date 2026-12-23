package com.wangzan101.mika.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.wangzan101.mika.cap.phone.PhoneServices

/**
 * Mika 是不是安卓的默认数字助理(系统里的「助理」角色),和去哪里设。这个角色普通 App 不能自己申请,
 * 只能由用户在系统设置里选;内置助手(shell 身份)连着时可以替用户一步设好,和用户在设置里选是同一个系统命令。
 */
object AssistantRole {
    fun held(context: Context): Boolean = runCatching {
        context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }.getOrDefault(false)

    /**
     * 系统里选默认数字助理的那一页:先「辅助与语音输入」,没有就「默认应用」,都没有打开设置首页。
     * 各家把这一项放的位置不同,能打开哪一页就打开哪一页。
     */
    fun settingsIntent(context: Context): Intent = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        .map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        .first { it.resolveActivity(context.packageManager) != null || it.action == Settings.ACTION_SETTINGS }

    fun command(packageName: String) = "cmd role add-role-holder ${RoleManager.ROLE_ASSISTANT} $packageName"

    /** 经内置助手设成默认数字助理;返回设好了没有。 */
    suspend fun setByShell(context: Context): Boolean {
        runCatching { PhoneServices.of(context).shellManager.commandRunner.exec(command(context.packageName)) }
        return held(context)
    }
}
