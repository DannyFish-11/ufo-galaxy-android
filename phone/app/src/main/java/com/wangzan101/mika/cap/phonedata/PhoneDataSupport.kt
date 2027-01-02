package com.wangzan101.mika.cap.phonedata

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.wangzan101.mika.core.device.shell.ShellCommandRunner
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.core.device.shell.PermissionCommands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 一组数据要的运行时权限和权限操作(appops);内置助手(shell)替 Mika 授。
 * [vendorPermissions] 是部分系统另加的权限(安卓原版没有):系统里定义了才算这一组要的,见 [ShellBroker.permissionsOf]。
 */
internal enum class Access(val permissions: List<String>, val appOps: List<String> = emptyList(), val vendorPermissions: List<String> = emptyList()) {
    Sms(listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS), listOf("WRITE_SMS")),
    CallLog(listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG)),
    Contacts(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    Calendar(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    Media(
        if (Build.VERSION.SDK_INT >= 33) listOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO")
        else listOf(Manifest.permission.READ_EXTERNAL_STORAGE),
        listOf("MANAGE_EXTERNAL_STORAGE"),
    ),
    Location(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)),
    Usage(emptyList(), listOf("GET_USAGE_STATS"), APP_LIST_PERMISSIONS),
    /** 已装应用列表:安卓原版靠清单里的 QUERY_ALL_PACKAGES;有的系统另要用户授「读取应用列表」。 */
    Apps(emptyList(), vendorPermissions = APP_LIST_PERMISSIONS),
    Phone(listOf(Manifest.permission.READ_PHONE_STATE)),
    Settings(listOf(PermissionCommands.WRITE_SECURE_SETTINGS), listOf("WRITE_SETTINGS")),
    Health(HealthData.permissions),
    None(emptyList());
}

/** 部分系统(如努比亚、小米)另加的「读取应用列表」运行时权限;没授时已装应用列表里只有 Mika 自己。 */
internal const val GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS"
private val APP_LIST_PERMISSIONS = listOf(GET_INSTALLED_APPS)

/** 这一组在本机要的运行时权限:原版的都要,厂商另加的只算系统里定义了的。 */
internal fun Access.applicablePermissions(defined: (String) -> Boolean): List<String> = permissions + vendorPermissions.filter(defined)

/**
 * 要跑的授权命令:缺的运行时权限各一条 `pm grant`;权限操作没设过,或 [recheck](调用方刚碰到 SecurityException,
 * 「设过了」的记录可能已过时:用户或系统又关掉了)时各一条 `appops set`。都不缺为空。
 */
internal fun grantCommands(pkg: String, user: Int, missing: List<String>, appOps: List<String>, opsApplied: Boolean, recheck: Boolean): List<String> {
    val ops = if (appOps.isNotEmpty() && (recheck || !opsApplied)) appOps else emptyList()
    return missing.map { "pm grant --user $user $pkg $it" } + ops.map { "appops set --user $user $pkg $it allow" }
}

/**
 * 已装应用列表只看得到 Mika 自己时不算读到:任何安卓上至少还有系统组件(android、系统界面等)。
 * 抛 SecurityException,交给补授权重试,仍不行工具报 permission_missing,不把只有自己的列表当结果。
 */
internal fun <T> requireOtherApps(installed: List<T>, ownPackage: String, name: (T) -> String): List<T> {
    if (installed.none { name(it) != ownPackage }) throw SecurityException(
        "Android lets Galaxy see only itself in the installed-apps list: reading the app list is not allowed " +
            "(some phones have a separate 'read installed apps' permission in Galaxy's app permissions).",
    )
    return installed
}

/**
 * 经内置助手(shell)跑命令、替 Mika 授权限。助手不在、命令失败时什么也不改,调用方照常往下走:
 * 拿不到权限的读写会抛 SecurityException,工具如实报 permission_missing,原来经界面的路照样能用。
 */
internal class ShellBroker(
    private val context: Context,
    private val runnerOf: () -> ShellCommandRunner?,
    /** 内置助手的 Binder(连着时);录系统声音、读剪贴板用。 */
    val helper: () -> IMikaShell?,
) {
    private val pkg = context.packageName
    val user = Process.myUid() / 100_000
    private val runner get() = runCatching { runnerOf() }.getOrNull()

    /** 跑一条 shell 命令;返回 (退出码, 输出)。没有能用的助手为 null。 */
    suspend fun run(command: String): Pair<Int?, String>? {
        currentCoroutineContext().ensureActive()
        val r = runner ?: return null
        val out = try {
            r.exec(PermissionCommands.checked(command))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return PermissionCommands.exitCode(out) to out.lines().filterNot { it.trim().startsWith(PermissionCommands.EXIT_MARK) }.joinToString("\n").trim()
    }

    suspend fun ok(command: String): Boolean = run(command)?.first == 0

    fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** 系统里有没有定义这项权限(厂商另加的权限只在它们的系统上有)。 */
    private fun defined(permission: String) = definedPermissions.getOrPut(permission) {
        runCatching { context.packageManager.getPermissionInfo(permission, 0) }.isSuccess
    }

    /** 这一组在本机要的运行时权限。 */
    fun permissionsOf(access: Access) = access.applicablePermissions(::defined)

    /**
     * 缺哪项补哪项;都有了就不碰助手。返回此刻运行时权限是否都有了(权限操作不核对,只尽力设)。
     * 权限操作设过一次就记下,之后不再经助手;[recheck] 为真(刚碰到 SecurityException)时不信这个记录,再设一次。
     */
    suspend fun ensure(access: Access, recheck: Boolean = false): Boolean {
        val permissions = permissionsOf(access)
        val missing = permissions.filterNot(::has)
        val commands = grantCommands(pkg, user, missing, access.appOps, access in opsApplied, recheck)
        if (commands.isEmpty()) return true
        commands.forEach { run(it) }
        if (access.appOps.isNotEmpty()) opsApplied += access
        return permissions.all(::has)
    }

    /** 内置助手连上时一次补齐([PhoneDataAutoGrant]):每一组都试一次,返回没授上的权限。 */
    suspend fun ensureAll(): List<String> {
        Access.entries.forEach { ensure(it, recheck = true) }
        return Access.entries.flatMap(::permissionsOf).distinct().filterNot(::has)
    }

    private companion object {
        val opsApplied = java.util.Collections.synchronizedSet(mutableSetOf<Access>())
        val definedPermissions = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    }
}

internal fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.i(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.limit(default: Int = 50) = (i("limit") ?: default).coerceIn(1, 500)

/** ISO 日期、日期时间(本地时区)或毫秒时间戳;认不出为 null。 */
internal fun parseTime(raw: String?): Long? {
    val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    v.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
    val zone = ZoneId.systemDefault()
    return runCatching { OffsetDateTime.parse(v).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(v.replace(' ', 'T') + ":00").atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(v).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
}

/** 时间范围的终点:只给日期时取当天最后一毫秒(调用处按「不晚于」比较),其余同 [parseTime]。 */
internal fun parseTimeEnd(raw: String?): Long? {
    val day = raw?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return parseTime(raw)
    return day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
}

private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
internal fun iso(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(LOCAL)

/** 日历时间:全天事件按 UTC 的日期给(存储约定就是 UTC 零点),其余按本地时间。 */
internal fun calendarTime(ms: Long, allDay: Boolean): String =
    if (allDay) java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
    else iso(ms)

internal fun okResult(b: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject { put("ok", true); b() }
internal fun failResult(code: String, message: String) = buildJsonObject { put("ok", false); put("error", code); put("message", message) }

/**
 * 写完读回:before、after 照实给;changed 看前后是否不同;verified 看读回是否等于 [expected](没给时同 changed)。
 * 核对不上时另标 state_change_unconfirmed,模型要先读一次再下结论。
 */
internal fun readback(before: JsonElement?, after: JsonElement?, expected: JsonElement? = null, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("ok", true)
    before?.let { put("before", it) }
    after?.let { put("after", it) }
    expected?.let { put("expected", it) }
    val changed = before != after
    val verified = if (expected != null) after == expected else changed
    put("changed", changed)
    put("verified", verified)
    if (!verified) put("state_change_unconfirmed", true)
    extra()
}

internal fun prim(v: String?): JsonElement = JsonPrimitive(v)
