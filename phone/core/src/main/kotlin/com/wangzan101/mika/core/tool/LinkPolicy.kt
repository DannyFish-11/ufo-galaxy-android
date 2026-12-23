package com.wangzan101.mika.core.tool


/**
 * open_link 能打开什么。分发器执行前查一次,外壳服务启动前再查一次。
 * 设置页认任何 `android.settings.*` 动作(安卓公开的设置页动作都在这个前缀下;这台手机没有的页面打开时报 link_unresolved),
 * 可带 `package:<包名>` 指定是哪个 App 的页面(应用详情页必须带)。打开 Mika 自己的应用详情等页面由确认关卡按「作用在 Mika 自己身上」拦。
 * 链接拒绝文件与脚本类协议,网页链接必须指定 App(否则会落到浏览器里)。
 */
object LinkPolicy {
    const val APP_DETAILS = "android.settings.APPLICATION_DETAILS_SETTINGS"

    /** 设置页动作的形状。 */
    private val SETTINGS_ACTION = Regex("^android\\.settings\\.[A-Z0-9_]+$")

    /** 常用的设置页动作(写进工具说明当例子;能打开的不止这些,见 [SETTINGS_ACTION])。 */
    val SETTINGS_ACTIONS: Set<String> = setOf(
        "android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.BLUETOOTH_SETTINGS",
        "android.settings.DISPLAY_SETTINGS", "android.settings.SOUND_SETTINGS", "android.settings.BATTERY_SAVER_SETTINGS",
        APP_DETAILS, "android.settings.APPLICATION_SETTINGS", "android.settings.DATE_SETTINGS",
        "android.settings.LOCALE_SETTINGS", "android.settings.DEVICE_INFO_SETTINGS", "android.settings.LOCATION_SOURCE_SETTINGS",
        "android.settings.INTERNAL_STORAGE_SETTINGS", "android.settings.ACCESSIBILITY_SETTINGS",
        "android.settings.NFC_SETTINGS", "android.settings.AIRPLANE_MODE_SETTINGS", "android.settings.DATA_USAGE_SETTINGS",
        "android.settings.NOTIFICATION_SETTINGS", "android.settings.ZEN_MODE_SETTINGS", "android.settings.CAST_SETTINGS",
        "android.settings.HOTSPOT_SETTINGS", "android.settings.VPN_SETTINGS", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS",
    )

    /** 拒绝的协议;真机测试按这张表逐个验外壳侧也拦得住。 */
    val BLOCKED_SCHEMES: Set<String> = setOf("intent", "file", "content", "javascript", "data", "about", "blob")
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    /** 安卓包名的形状;分发器检查 package / app 参数也用它。 */
    val PACKAGE = Regex("^[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+$")
    private const val MAX_URI = 2000

    /**
     * [uri] 是不是 [sites] 里某个(包名, 域名)上的网页链接,并且指定由那个包打开:http(s)、主机就是那个域名或它的子域名,
     * 不带用户名、端口。只看「是不是这个服务自家的网址」;那个 App 接不接这个网址,打开时由系统按它声明的链接范围判断
     * (外壳带着包名查,没人接就返回 link_unresolved,不会落到浏览器)。
     */
    fun onSite(uri: String?, pkg: String?, sites: Set<Pair<String, String>>): Boolean {
        if (uri == null || pkg == null || sites.isEmpty()) return false
        val u = runCatching { java.net.URI(uri) }.getOrNull() ?: return false
        if (u.scheme?.lowercase() !in setOf("http", "https") || u.rawUserInfo != null || u.port != -1) return false
        val host = u.host?.lowercase()?.removeSuffix(".")?.takeIf { it.isNotEmpty() } ?: return false
        return sites.any { (p, d) ->
            val domain = d.trim().lowercase().removeSuffix(".")
            p == pkg && domain.isNotEmpty() && (host == domain || host.endsWith(".$domain"))
        }
    }

    /** null = 允许;否则是给模型看的错误说明。 */
    fun check(action: String?, uri: String?, pkg: String?): String? {
        if (action == null && uri == null) return "Give uri, or action for an Android settings page."
        if (pkg != null && !PACKAGE.matches(pkg)) return "package must be an Android package name."
        if (uri != null && (uri.length > MAX_URI || uri.any { it.isWhitespace() || it.isISOControl() })) {
            return "uri must be at most $MAX_URI characters without spaces."
        }
        if (action != null) {
            if (!SETTINGS_ACTION.matches(action)) return "action must be an Android settings action (android.settings.*), e.g. ${SETTINGS_ACTIONS.take(3).joinToString()}."
            if (pkg != null) return "package is not used with action."
            val target = uri?.takeIf { it.startsWith("package:") }?.removePrefix("package:")
            if (uri != null && (target == null || !PACKAGE.matches(target))) return "With action, uri can only be package:<package name>, e.g. package:com.example.app."
            if (action == APP_DETAILS && target == null) return "$APP_DETAILS needs uri package:<package name>, e.g. package:com.example.app."
            return null
        }
        val scheme = SCHEME.find(uri!!)?.groupValues?.get(1)?.lowercase() ?: return "uri must start with a scheme, e.g. https:// or app://."
        if (scheme in BLOCKED_SCHEMES) return "$scheme: links are not supported by phone_open_link."
        if (scheme == "package") return "package: uris are only for action $APP_DETAILS."
        if ((scheme == "http" || scheme == "https") && pkg == null) {
            return "A web link needs package (the app that should open it); otherwise it would open in a browser."
        }
        return null
    }
}
