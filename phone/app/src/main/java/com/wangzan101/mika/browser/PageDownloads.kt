package com.wangzan101.mika.browser

import com.wangzan101.mika.cap.web.WebDownloads

/**
 * 页面自己触发的下载走哪条路,以及 blob:/data: 这类系统下载服务取不到的内容叫什么名字。
 * http(s) 交给系统下载(或带 Cookie 由应用下载);blob: 让页面脚本读出来;data: 直接解;别的地址(如 intent:)不下载。
 */
internal object PageDownloads {
    /** blob:/data: 的内容整份在内存里过一遍,超过这么大(字节)的不下载;与 Agent 下载的同类上限一致。 */
    const val MAX_BYTES = 20L shl 20

    enum class Kind { WEB, BLOB, DATA }

    /** 页面自己生成的内容(blob:、data:)存进下载目录的结果:[name] 是实际保存的名字,没存下为 null。 */
    data class LocalSave(val name: String?, val tooLarge: Boolean = false)

    /** [url] 的下载走哪条路;不下载的地址为 null。协议名大小写都认(见 [normalized])。 */
    fun kind(url: String): Kind? = when {
        url.startsWith("http://", true) || url.startsWith("https://", true) -> Kind.WEB
        url.startsWith("blob:", true) -> Kind.BLOB
        url.startsWith("data:", true) -> Kind.DATA
        else -> null
    }

    /**
     * 认得的协议名统一成小写(HTTP:// → http://),其余原样:分流、查 Cookie、交给系统下载都用同一个地址,
     * 不会一处认大写协议、另一处不认。不认得的协议(含没有 `://` 的写法)原样给回,不动主机名之类的部分。
     */
    fun normalized(url: String): String {
        val colon = url.indexOf(':')
        if (colon <= 0) return url
        val lower = url.substring(0, colon).lowercase()
        if (lower != "http" && lower != "https" && lower != "blob" && lower != "data") return url
        return lower + url.substring(colon)
    }

    /**
     * 保存时用的名字:响应头里的名字在前,页面给的名字(`<a download>`)其次,都没有用 download;
     * 没有扩展名时按类型补一个。名字是网页给的,清洗规则与 Agent 下载相同(见 [WebDownloads.cleanName])。
     */
    fun name(contentDisposition: String?, pageName: String?, mime: String?): String =
        WebDownloads.fileName(contentDisposition, "", mime, suggested = pageName)

    /** 交给系统下载库的类型:去掉参数,只留 `type/subtype` 这种形状;网页给的不像类型时为 null。 */
    fun mimeOf(raw: String?): String? =
        raw?.substringBefore(';')?.trim()?.lowercase()?.takeIf { MIME.matches(it) }

    private val MIME = Regex("""^[a-z0-9!#${'$'}&^_.+-]+/[a-z0-9!#${'$'}&^_.+-]+$""")
}
