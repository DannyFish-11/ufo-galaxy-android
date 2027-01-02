package com.wangzan101.mika.chat.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlin.random.Random

/**
 * 空对话里的一条示例:点了把 [task] 的提示词填进输入框,胶囊上写 [task] 的标题;[icon] 是灰色线条小图标。
 * [scene] 用来把同类错开。
 */
internal data class Idea(val task: RecommendedTask, val icon: ImageVector, val scene: String? = null)

/** 空对话最多放几条示例。 */
internal const val EMPTY_IDEAS = 3

/** 案例库凑不够时补位的示例:文字 + 用哪类系统动作找到接它的 App,任何安卓手机都有。找不到 App 的不用。 */
private class Seed(val id: String, val text: Int, val intent: () -> Intent, val icon: ImageVector)

private val seeds = listOf(
    Seed("maps", R.string.chat_idea_maps, { Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=coffee")) }, MikaIcons.Car),
    Seed("camera", R.string.chat_idea_camera, { Intent(MediaStore.ACTION_IMAGE_CAPTURE) }, MikaIcons.Camera),
    Seed("sms", R.string.chat_idea_sms, { Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) }, MikaIcons.Message),
    Seed("news", R.string.chat_idea_news, { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")) }, MikaIcons.Search),
    Seed("dark", R.string.chat_idea_dark, { Intent(Settings.ACTION_SETTINGS) }, MikaIcons.Moon),
    Seed("music", R.string.chat_idea_music, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC) }, MikaIcons.Video),
    Seed("email", R.string.chat_idea_email, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL) }, MikaIcons.Message),
    Seed("screenshot", R.string.chat_idea_screenshot, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY) }, MikaIcons.Photo),
    Seed("meeting", R.string.chat_idea_meeting, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR) }, MikaIcons.Calendar),
)

/** 用户点过的推广记在这里,以后不再给看。 */
internal object PromoSeen {
    private const val PREFS = "chat_empty_state"
    private const val KEY = "promos_done"
    fun all(context: Context): Set<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty()
    fun mark(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, emptySet()).orEmpty() + id).apply()
    }
}

/**
 * 排出空对话的示例:从案例库里随机挑,尽量每条场景不同;案例库凑不够(手机上没装那些 App)再用系统动作的示例补。
 */
internal fun pickIdeas(library: List<Idea>, random: Random, filler: () -> List<Idea>): List<Idea> {
    val out = ArrayList<Idea>()
    val pool = library.shuffled(random).toMutableList()
    while (out.size < EMPTY_IDEAS && pool.isNotEmpty()) {
        val used = out.mapNotNullTo(HashSet()) { it.scene }
        val next = pool.firstOrNull { it.scene !in used } ?: pool.first()
        out += next
        pool -= next
    }
    if (out.size < EMPTY_IDEAS) out += filler().shuffled(random).take(EMPTY_IDEAS - out.size)
    return out
}

/** 读 PackageManager,放在后台线程调用。 */
internal fun loadEmptyIdeas(context: Context, random: Random): List<Idea> {
    val pm = context.packageManager
    fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)
    fun handler(intent: Intent): String? = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.firstOrNull { it != "android" && !isOwn(context, it) }
    }.getOrNull()

    val library = IdeaLibrary.load(context, uiLocale()).mapIndexedNotNull { i, e ->
        if (e.packages.none(::installed)) return@mapIndexedNotNull null
        Idea(RecommendedTask("idea-lib-$i", e.text, e.text), sceneIcon(e.scene), e.scene)
    }
    return pickIdeas(library, random) {
        seeds.mapNotNull { seed ->
            handler(seed.intent()) ?: return@mapNotNull null
            val text = tr(seed.text)
            Idea(RecommendedTask("idea-${seed.id}", text, text), seed.icon)
        }
    }
}

/** Mika 自己(以及开发版、测试版)不算接示例的 App。 */
private fun isOwn(context: Context, pkg: String) = pkg == context.packageName || com.wangzan101.mika.core.proactive.NoticeFilter.isSelf(pkg)

/** 案例库的场景 → 图标。 */
internal fun sceneIcon(scene: String): ImageVector = when (scene) {
    "food" -> MikaIcons.Cup
    "shop" -> MikaIcons.Bag
    "go" -> MikaIcons.Car
    "fun" -> MikaIcons.Video
    "social" -> MikaIcons.Message
    "news" -> MikaIcons.Search
    else -> MikaIcons.Spark
}
