package com.wangzan101.mika.cap.phone

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import com.wangzan101.mika.core.learn.knowledge.AppKind
import com.wangzan101.mika.core.learn.knowledge.AppKindLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 问系统这台手机上负责某一类的 App:标准的 App 类别、能接这类动作的。
 * 不写任何厂商的包名,手机自己说了算。能看到的包由清单里列可启动 App 的 `<queries>` 决定。
 */
class SystemAppKinds(private val context: Context) : AppKindLookup {
    override suspend fun holders(kind: AppKind): List<String> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        fun main(category: String) = Intent(Intent.ACTION_MAIN).addCategory(category)
        val intents = when (kind) {
            AppKind.CALCULATOR -> listOf(main(Intent.CATEGORY_APP_CALCULATOR))
            AppKind.CALENDAR -> listOf(main(Intent.CATEGORY_APP_CALENDAR))
            AppKind.CAMERA -> listOf(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            AppKind.CLOCK -> listOf(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            AppKind.GALLERY -> listOf(main(Intent.CATEGORY_APP_GALLERY))
            AppKind.CONTACTS -> listOf(main(Intent.CATEGORY_APP_CONTACTS))
            AppKind.DIALER -> listOf(Intent(Intent.ACTION_DIAL))
            AppKind.MESSAGES -> listOf(main(Intent.CATEGORY_APP_MESSAGING))
            AppKind.EMAIL -> listOf(main(Intent.CATEGORY_APP_EMAIL))
            AppKind.BROWSER -> listOf(main(Intent.CATEGORY_APP_BROWSER))
            AppKind.MAPS -> listOf(main(Intent.CATEGORY_APP_MAPS))
            AppKind.MUSIC -> listOf(main(Intent.CATEGORY_APP_MUSIC))
            AppKind.FILES -> if (Build.VERSION.SDK_INT >= 29) listOf(main(Intent.CATEGORY_APP_FILES)) else emptyList()
            AppKind.WEATHER -> if (Build.VERSION.SDK_INT >= 31) listOf(main(Intent.CATEGORY_APP_WEATHER)) else emptyList()
            AppKind.RECORDER -> listOf(Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION))
            // 笔记只有角色(ROLE_NOTES),普通 App 查不到别人是不是持有者:交给显示名那一层
            AppKind.NOTES -> emptyList()
        }
        val byIntent = intents.flatMap { i -> runCatching { pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName } }.getOrDefault(emptyList()) }
        byIntent.distinct()
    }
}
