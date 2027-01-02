package com.wangzan101.mika.cap.phonedata

import android.app.Notification
import android.content.Context
import com.wangzan101.mika.MikaApp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 通知栏里现有的通知。通知访问权限连着时从监听服务直接拿(和主动能力开没开无关);没连上时由内置助手跑
 * `dumpsys notification --noredact` 拿原文。都拿不到才报错。notices_read(主动能力攒的这两天记录与归纳)照旧在。
 */
internal class NotificationData(private val context: Context, private val shell: ShellBroker) {
    suspend fun read(args: JsonObject): JsonObject {
        val q = args.s("query")
        val pkg = args.s("key")
        val limit = args.limit(50)
        val active = runCatching { (context.applicationContext as MikaApp).proactive.activeNotifications() }.getOrNull()
        if (active != null) {
            val items = active.asSequence()
                .filter { pkg == null || it.packageName == pkg }
                .map { sbn ->
                    val e = sbn.notification.extras
                    Triple(sbn, e.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString())
                }
                .filter { (_, t, x) -> q == null || listOfNotNull(t, x).any { it.contains(q, ignoreCase = true) } }
                .sortedByDescending { it.first.postTime }
                .take(limit)
                .map { (sbn, t, x) -> buildJsonObject {
                    put("app", sbn.packageName); put("time", iso(sbn.postTime))
                    t?.let { put("title", it) }; x?.let { put("text", it) }
                    put("ongoing", sbn.isOngoing); put("key", sbn.key)
                } }.toList()
            return okResult { put("source", "listener"); put("count", items.size); put("notifications", JsonArray(items)) }
        }
        val out = shell.run("dumpsys notification --noredact")?.takeIf { it.first == 0 }?.second
            ?: return failResult("notifications_unavailable",
                "Galaxy has no notification access and the built-in helper is not running. Pull down the notification shade on screen instead.")
        // dumpsys 的格式各家不一:按 NotificationRecord 切段,只挑包名、标题、正文几行
        val items = out.split("NotificationRecord(").drop(1).mapNotNull { block ->
            val p = Regex("pkg=(\\S+)").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = Regex("android\\.title=\\S+ \\((.*)\\)").find(block)?.groupValues?.get(1)
            val text = (Regex("android\\.bigText=\\S+ \\((.*)\\)").find(block) ?: Regex("android\\.text=\\S+ \\((.*)\\)").find(block))?.groupValues?.get(1)
            if (pkg != null && p != pkg) return@mapNotNull null
            if (q != null && listOfNotNull(title, text).none { it.contains(q, ignoreCase = true) }) return@mapNotNull null
            buildJsonObject { put("app", p); title?.let { put("title", it) }; text?.let { put("text", it) } }
        }.distinct().take(limit)
        return okResult { put("source", "shell"); put("count", items.size); put("notifications", JsonArray(items)) }
    }
}
