package com.wangzan101.mika.cap.phonedata

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.UserHandle
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SubscriptionManager
import com.wangzan101.mika.core.device.shell.PermissionCommands
import com.wangzan101.mika.device.MainScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume

/** 媒体与文件索引、设备状态、位置、使用时长、App 存储占用、系统设置与开关、屏幕、剪贴板。 */
internal class DeviceData(private val context: Context, private val shell: ShellBroker) {
    private val resolver = context.contentResolver
    private val pm = context.packageManager

    // ---- 媒体 ----

    fun media(args: JsonObject): JsonObject {
        val uri = MediaStore.Files.getContentUri("external")
        val sel = mutableListOf<String>(); val vals = mutableListOf<String>()
        when (args.s("type")) {
            "image" -> sel += "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}"
            "video" -> sel += "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}"
            "audio" -> sel += "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}"
            "file" -> sel += "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_NONE}"
        }
        args.s("query")?.let { sel += "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"; vals += "%$it%" }
        parseTime(args.s("from"))?.let { sel += "${MediaStore.MediaColumns.DATE_MODIFIED} >= ?"; vals += (it / 1000).toString() }
        parseTimeEnd(args.s("to"))?.let { sel += "${MediaStore.MediaColumns.DATE_MODIFIED} <= ?"; vals += (it / 1000).toString() }
        val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATA)
        val items = mutableListOf<JsonObject>()
        resolver.query(uri, cols, sel.joinToString(" AND ").ifEmpty { null }, vals.toTypedArray().ifEmpty { null },
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
            while (items.size < args.limit() && c.moveToNext()) items += buildJsonObject {
                val id = c.getLong(0)
                put("id", id.toString()); put("name", c.getString(1)); put("mime", c.getString(2)); put("bytes", c.getLong(3))
                put("modified", iso(c.getLong(4) * 1000))
                put("folder", c.getString(5)); c.getString(6)?.let { put("path", it) }
                put("uri", ContentUris.withAppendedId(uri, id).toString())
            }
        }
        return okResult { put("count", items.size); put("files", JsonArray(items)) }
    }

    /** copy_media_to_workspace:id(或 media 结果里的 content:// uri)对应的 uri 和显示名;找不到为 null。 */
    fun mediaSource(id: String): Pair<android.net.Uri, String>? {
        val uri = if (id.startsWith("content://")) android.net.Uri.parse(id)
            else ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id.toLongOrNull() ?: return null)
        val name = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return null
        return uri to name
    }

    // ---- 设备状态 ----

    @SuppressLint("MissingPermission")
    fun status(): JsonObject = okResult {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val bm = context.getSystemService(BatteryManager::class.java)
        put("battery", buildJsonObject {
            put("percent", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            put("charging", bm.isCharging)
            battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }?.let { put("temp_c", it / 10.0) }
        })
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        put("network", when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        })
        put("toggles", buildJsonObject { TOGGLES.forEach { t -> toggleState(t)?.let { put(t, it) } } })
        val stat = StatFs(Environment.getDataDirectory().path)
        put("storage", buildJsonObject { put("free_gb", stat.availableBytes / 1e9); put("total_gb", stat.totalBytes / 1e9) })
        val audio = context.getSystemService(AudioManager::class.java)
        put("volume", buildJsonObject {
            for ((name, stream) in listOf("media" to AudioManager.STREAM_MUSIC, "ring" to AudioManager.STREAM_RING, "alarm" to AudioManager.STREAM_ALARM, "call" to AudioManager.STREAM_VOICE_CALL)) {
                put(name, "${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)}")
            }
            put("ringer", when (audio.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal" })
        })
        put("screen", buildJsonObject {
            put("on", MainScreen(context).on)
            put("brightness", Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1))
            put("auto_brightness", Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1)
        })
        runCatching {
            val subs = context.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty()
            put("sims", JsonArray(subs.map { s -> buildJsonObject {
                put("sim", s.subscriptionId.toString()); put("slot", s.simSlotIndex); put("carrier", s.carrierName?.toString())
                put("display_name", s.displayName?.toString())
            } }))
        }
        put("model", "${Build.MANUFACTURER} ${Build.MODEL}"); put("android", Build.VERSION.RELEASE)
    }

    // ---- 位置 ----

    @SuppressLint("MissingPermission")
    suspend fun location(): JsonObject {
        val lm = context.getSystemService(LocationManager::class.java)
        if (!lm.isLocationEnabled) return failResult("location_off", "Location is turned off; phone_data_write kind=toggle target=location op=on turns it on.")
        val providers = listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in lm.allProviders && lm.isProviderEnabled(it) }
        var loc: Location? = null
        if (Build.VERSION.SDK_INT >= 30) for (p in providers) {
            loc = withTimeoutOrNull(LOCATION_WAIT_MS) {
                suspendCancellableCoroutine { c -> lm.getCurrentLocation(p, null, context.mainExecutor) { c.resume(it) } }
            }
            if (loc != null) break
        }
        if (loc == null) loc = providers.mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
        val l = loc ?: return failResult("location_unavailable", "Could not get a position right now.")
        val address = runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(context).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()?.getAddressLine(0)
        }.getOrNull()
        return okResult {
            put("lat", l.latitude); put("lon", l.longitude); put("accuracy_m", l.accuracy.toDouble())
            put("time", iso(l.time)); put("provider", l.provider); address?.let { put("address", it) }
        }
    }

    // ---- 使用时长、App ----

    fun usage(args: JsonObject): JsonObject {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val to = parseTimeEnd(args.s("to")) ?: System.currentTimeMillis()
        val from = parseTime(args.s("from")) ?: java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val stats = usm.queryAndAggregateUsageStats(from, to)
        if (stats.isEmpty()) throw SecurityException("Usage access is not granted to Galaxy.")
        val only = args.s("key")
        val items = stats.values.filter { it.totalTimeInForeground > 0 && (only == null || it.packageName == only) }
            .sortedByDescending { it.totalTimeInForeground }.take(args.limit(30)).map { s -> buildJsonObject {
                put("package", s.packageName); put("app", label(s.packageName))
                put("minutes", s.totalTimeInForeground / 60_000); put("last_used", iso(s.lastTimeUsed))
            } }
        return okResult { put("from", iso(from)); put("to", iso(to)); put("apps", JsonArray(items)) }
    }

    /** 按安装包和用户数据总量倒序列出应用;dataBytes 已包含 cacheBytes。 */
    suspend fun storage(args: JsonObject): JsonObject {
        val manager = context.getSystemService(StorageStatsManager::class.java)
            ?: return failResult("storage_stats_unavailable", "Android StorageStatsManager is unavailable.")
        val installed = installedApps()
        return storageReport(installed, args.limit(), { it.packageName }) { info ->
            val stats = manager.queryStatsForPackage(info.storageUuid, info.packageName, UserHandle.getUserHandleForUid(info.uid))
            val appName = runCatching { pm.getApplicationLabel(info).toString() }.getOrNull()?.takeIf(String::isNotBlank) ?: info.packageName
            StorageRow(info.packageName, appName, stats.appBytes, stats.dataBytes, stats.cacheBytes)
        }
    }

    /** 已装应用;只看得到 Mika 自己时抛 SecurityException(见 [requireOtherApps])。 */
    private fun installedApps(): List<ApplicationInfo> = requireOtherApps(pm.getInstalledApplications(0), context.packageName) { it.packageName }

    private fun label(pkg: String) = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()

    fun apps(args: JsonObject): JsonObject {
        args.s("key")?.let { pkg ->
            val info = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) }.getOrNull()
                // 查不到可能是看不见别的应用,不是没装:看不见时抛 SecurityException 走补授权
                ?: run { installedApps(); return failResult("not_found", "No installed package $pkg.") }
            val ai = info.applicationInfo
            return okResult {
                put("package", pkg); put("app", label(pkg)); put("version", info.versionName)
                put("system", ai != null && ai.flags and ApplicationInfo.FLAG_SYSTEM != 0); put("enabled", ai?.enabled == true)
                put("installed", iso(info.firstInstallTime)); put("updated", iso(info.lastUpdateTime))
                ai?.let { put("target_sdk", it.targetSdkVersion) }
                val perms = info.requestedPermissions.orEmpty()
                val flags = info.requestedPermissionsFlags
                put("granted", JsonArray(perms.indices.filter { flags != null && flags[it] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }.map { JsonPrimitive(perms[it]) }))
            }
        }
        val q = args.s("query")?.lowercase()
        val all = installedApps()
        val items = all.asSequence().map { it to (pm.getApplicationLabel(it).toString()) }
            .filter { (ai, name) -> (q == null || name.lowercase().contains(q) || ai.packageName.contains(q)) && (args.s("type") == "all" || ai.flags and ApplicationInfo.FLAG_SYSTEM == 0 || pm.getLaunchIntentForPackage(ai.packageName) != null) }
            .sortedBy { it.second }.take(args.limit(200)).map { (ai, name) -> buildJsonObject {
                put("package", ai.packageName); put("app", name); put("enabled", ai.enabled)
                put("system", ai.flags and ApplicationInfo.FLAG_SYSTEM != 0)
            } }.toList()
        return okResult { put("count", items.size); put("apps", JsonArray(items)) }
    }

    // ---- 系统设置 ----

    private fun namespace(args: JsonObject) = (args.s("type") ?: "system").also {
        if (it !in setOf("system", "secure", "global")) throw IllegalArgumentException("type must be system, secure or global")
    }

    private fun setting(ns: String, key: String): String? = when (ns) {
        "secure" -> Settings.Secure.getString(resolver, key)
        "global" -> Settings.Global.getString(resolver, key)
        else -> Settings.System.getString(resolver, key)
    }

    suspend fun settingRead(args: JsonObject): JsonObject {
        val ns = namespace(args)
        val key = args.s("key") ?: args.s("target")
        if (key != null) return okResult { put("type", ns); put("key", key); put("value", setting(ns, key)) }
        val listed = shell.run("settings list $ns")?.second
            ?: return failResult("shell_unavailable", "Listing settings needs the built-in helper; give a key to read one setting.")
        val q = args.s("query")?.lowercase()
        val lines = listed.lines().filter { it.contains('=') && (q == null || it.lowercase().contains(q)) }.take(args.limit(300))
        return okResult { put("type", ns); put("settings", JsonArray(lines.map(::JsonPrimitive))) }
    }

    suspend fun settingWrite(args: JsonObject): JsonObject {
        val ns = namespace(args)
        val key = args.s("target") ?: args.s("key") ?: return failResult("missing_target", "target is the setting key.")
        val value = args.s("value")
        val before = setting(ns, key)
        val cmd = if (value == null) "settings delete $ns $key" else "settings put $ns $key ${PermissionCommands.quote(value)}"
        if (!shell.ok(cmd)) runCatching {
            when (ns) {
                "secure" -> Settings.Secure.putString(resolver, key, value)
                "global" -> Settings.Global.putString(resolver, key, value)
                else -> Settings.System.putString(resolver, key, value)
            }
        }
        return readback(prim(before), prim(setting(ns, key)), prim(value)) { put("type", ns); put("key", key) }
    }

    // ---- 开关 ----

    @SuppressLint("MissingPermission")
    private fun toggleState(t: String): Boolean? = runCatching {
        when (t) {
            "wifi" -> context.getSystemService(WifiManager::class.java).isWifiEnabled
            "bluetooth" -> Settings.Global.getInt(resolver, "bluetooth_on", 0) != 0
            "mobile_data" -> Settings.Global.getInt(resolver, "mobile_data", 0) != 0
            "airplane" -> Settings.Global.getInt(resolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
            "location" -> context.getSystemService(LocationManager::class.java).isLocationEnabled
            "nfc" -> NfcAdapter.getDefaultAdapter(context)?.isEnabled
            "dnd" -> context.getSystemService(NotificationManager::class.java).currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            "auto_rotate" -> Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
            else -> null
        }
    }.getOrNull()

    suspend fun toggle(args: JsonObject): JsonObject {
        val t = args.s("target") ?: return failResult("missing_target", "target is one of ${TOGGLES.joinToString()}.")
        if (t !in TOGGLES) return failResult("bad_target", "target is one of ${TOGGLES.joinToString()}.")
        val on = when (args.s("op") ?: args.s("value")) { "on", "true", "1", "enable" -> true; "off", "false", "0", "disable" -> false; else -> return failResult("bad_op", "op is on or off.") }
        val before = toggleState(t)
        val e = if (on) "enable" else "disable"
        val commands = when (t) {
            "wifi" -> listOf("svc wifi $e", "cmd wifi set-wifi-enabled ${if (on) "enabled" else "disabled"}")
            "bluetooth" -> listOf("cmd bluetooth_manager $e", "svc bluetooth $e")
            "mobile_data" -> listOf("svc data $e")
            "airplane" -> listOf("cmd connectivity airplane-mode $e")
            "location" -> listOf("cmd location set-location-enabled $on")
            "nfc" -> listOf("svc nfc $e")
            "dnd" -> listOf("cmd notification set_dnd ${if (on) "on" else "off"}")
            else -> listOf("settings put system accelerometer_rotation ${if (on) 1 else 0}")
        }
        for (c in commands) {
            shell.run(c) ?: return failResult("shell_unavailable", "Switching $t needs the built-in helper; open Settings instead.")
            if (waitFor { toggleState(t) == on }) break
        }
        return readback(JsonPrimitive(before), JsonPrimitive(toggleState(t)), JsonPrimitive(on)) { put("target", t) }
    }

    private suspend fun waitFor(check: () -> Boolean): Boolean {
        repeat(10) { if (check()) return true; delay(300) }
        return check()
    }

    // ---- App 管理 ----

    private fun appState(pkg: String): JsonElement {
        val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return JsonPrimitive("not_installed")
        return JsonPrimitive(if (ai.enabled) "enabled" else "disabled")
    }

    suspend fun app(args: JsonObject): JsonObject {
        val pkg = args.s("target") ?: return failResult("missing_target", "target is the package name.")
        val op = args.s("op") ?: return failResult("missing_op", "op is force_stop, disable, enable, uninstall, clear_data, grant or revoke.")
        val u = shell.user
        if (op == "grant" || op == "revoke") {
            val perm = args.s("value") ?: return failResult("missing_value", "value is the permission name.")
            fun granted() = JsonPrimitive(pm.checkPermission(perm, pkg) == PackageManager.PERMISSION_GRANTED)
            val before = granted()
            shell.run("pm $op --user $u $pkg $perm") ?: return failResult("shell_unavailable", "Changing permissions needs the built-in helper.")
            return readback(before, granted(), JsonPrimitive(op == "grant")) { put("package", pkg); put("permission", perm) }
        }
        if (op == "force_stop" || op == "clear_data") {
            suspend fun pid() = JsonPrimitive(shell.run("pidof $pkg")?.second?.takeIf { it.isNotBlank() } ?: "")
            val before = pid()
            val r = shell.run(if (op == "force_stop") "am force-stop --user $u $pkg" else "pm clear --user $u $pkg")
                ?: return failResult("shell_unavailable", "This needs the built-in helper.")
            return readback(before, pid(), JsonPrimitive("")) { put("package", pkg); put("op", op); put("exit", r.first); put("output", r.second.take(200)) }
        }
        val (cmd, expect) = when (op) {
            "disable" -> "pm disable-user --user $u $pkg" to "disabled"
            "enable" -> "pm enable --user $u $pkg" to "enabled"
            "uninstall" -> "pm uninstall --user $u $pkg" to "not_installed"
            else -> return failResult("bad_op", "op is force_stop, disable, enable, uninstall, clear_data, grant or revoke.")
        }
        val before = appState(pkg)
        val r = shell.run(cmd) ?: return failResult("shell_unavailable", "This needs the built-in helper.")
        return readback(before, appState(pkg), JsonPrimitive(expect)) { put("package", pkg); put("output", r.second.take(200)) }
    }

    // ---- 屏幕 ----

    suspend fun screen(args: JsonObject): JsonObject {
        val mainScreen = MainScreen(context)
        return when (val op = args.s("op") ?: return failResult("missing_op", "op is on, off, lock or brightness.")) {
            "on", "off", "lock" -> {
                val before = mainScreen.on
                // 亮屏先走助手的唤醒(按屏号只点亮主屏,见 DisplayWake),不行再发唤醒键
                val woke = op == "on" && withContext(Dispatchers.IO) { runCatching { shell.helper()?.wakeDevice() == true }.getOrDefault(false) }
                if (!woke) shell.run("input keyevent ${if (op == "on") "KEYCODE_WAKEUP" else "KEYCODE_SLEEP"}") ?: return failResult("shell_unavailable", "This needs the built-in helper.")
                waitFor { mainScreen.on == (op == "on") }
                readback(JsonPrimitive(before), JsonPrimitive(mainScreen.on), JsonPrimitive(op == "on")) { put("unit", "screen on") }
            }
            "brightness" -> {
                val v = args.s("value")?.toIntOrNull()?.coerceIn(0, 255) ?: return failResult("missing_value", "value is 0-255.")
                val before = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
                shell.run("settings put system screen_brightness_mode 0")
                shell.run("settings put system screen_brightness $v") ?: return failResult("shell_unavailable", "This needs the built-in helper.")
                readback(JsonPrimitive(before), JsonPrimitive(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)), JsonPrimitive(v))
            }
            else -> failResult("bad_op", "op is on, off, lock or brightness.")
        }
    }

    // ---- 剪贴板 ----

    private suspend fun clipNow(): String? {
        shell.helper()?.let { sh -> runCatching { sh.readClipText() }.getOrNull()?.let { return it } }
        return withContext(Dispatchers.Main) {
            runCatching { context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        }
    }

    suspend fun clipboard(): JsonObject {
        val text = clipNow()
        return okResult { put("text", text); if (text == null) put("note", "The clipboard is empty or Android did not let Galaxy read it.") }
    }

    suspend fun clipboardWrite(args: JsonObject): JsonObject {
        val text = args.s("value") ?: return failResult("missing_value", "value is the text to copy.")
        val before = clipNow()
        withContext(Dispatchers.Main) { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Galaxy", text)) }
        var after = clipNow()
        if (after != text) {
            shell.helper()?.let { runCatching { it.setClipText(text) } }
            after = clipNow()
        }
        return readback(prim(before), prim(after), prim(text))
    }

    private companion object {
        val TOGGLES = listOf("wifi", "bluetooth", "mobile_data", "airplane", "location", "nfc", "dnd", "auto_rotate")
        const val LOCATION_WAIT_MS = 15_000L
    }
}

/** 一个应用的存储占用;[dataBytes] 已包含 [cacheBytes]。 */
internal data class StorageRow(val pkg: String, val app: String, val appBytes: Long, val dataBytes: Long, val cacheBytes: Long) {
    val totalBytes get() = appBytes + dataBytes
}

/**
 * 逐个查已安装应用的存储占用,按总量倒序取前 [limit] 项。
 * 没有「使用情况访问」时查别的应用抛 [SecurityException](查 Mika 自己同 uid 不需要权限,会成功):遇到第一个就直接抛出,
 * 交给 [AndroidPhoneData] 补授权再试,仍不行由工具报 permission_missing,不返回只有 Mika 一项的列表。
 * 别的失败记下来照常往下;几百个包各一次系统调用,每个之前看一眼任务是否已取消。
 */
internal suspend fun <T> storageReport(installed: List<T>, limit: Int, name: (T) -> String, query: (T) -> StorageRow): JsonObject {
    val rows = ArrayList<StorageRow>(installed.size)
    val failures = mutableListOf<JsonObject>()
    for (info in installed) {
        currentCoroutineContext().ensureActive()
        try {
            rows += retryStorageQuery { query(info) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            failures += buildJsonObject {
                put("package", name(info))
                put("error", e.javaClass.simpleName)
            }
        }
    }
    val ranked = rows.sortedByDescending { it.totalBytes }.take(limit)
    return okResult {
        put("scanned_packages", installed.size)
        put("readable_packages", rows.size)
        put("failed_packages", failures.size)
        put("returned", ranked.size)
        put("apps", JsonArray(ranked.map { r ->
            buildJsonObject {
                put("package", r.pkg)
                put("app", r.app)
                put("app_bytes", r.appBytes)
                put("data_bytes", r.dataBytes)
                put("cache_bytes", r.cacheBytes)
                put("total_bytes", r.totalBytes)
            }
        }))
        if (failures.isNotEmpty()) put("failures", JsonArray(failures.take(3)))
    }
}

/** 系统存储统计初始化期间,第一次查询包可能暂时失败,最多重试一次;没权限([SecurityException])重试也没用,直接抛出。 */
internal fun <T> retryStorageQuery(query: () -> T): T = try {
    query()
} catch (e: CancellationException) {
    throw e
} catch (e: SecurityException) {
    throw e
} catch (_: Exception) {
    query()
}
