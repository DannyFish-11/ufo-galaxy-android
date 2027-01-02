package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.mcp.McpEndpoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

class RemoteOAuthTest {
    private val base = "https://mika.example.com"
    private var now = 1_000_000L
    private var stored: String? = null
    private fun server(issuer: String? = base) = RemoteOAuth({ issuer }, McpEndpoint.path, { stored }, { stored = it }, { now })

    private fun req(method: String, path: String, body: String = "", query: String = "", headers: Map<String, String> = emptyMap()) =
        HttpRequest(method, path, headers, body.toByteArray(), InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)), query = query, source = "relay|1.2.3.4")

    private fun json(r: HttpResponse) = Json.parseToJsonElement(r.body.toString(Charsets.UTF_8)) as JsonObject
    private fun form(vararg p: Pair<String, String>) = p.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }
    private fun query(location: String) = URI(location).rawQuery.split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
    }

    private val verifier = "a".repeat(50)
    private val redirect = "https://claude.ai/api/mcp/auth_callback"

    private fun register(oauth: RemoteOAuth, name: String = "Claude"): String {
        val r = oauth.handle(req("POST", RemoteOAuth.REGISTER, """{"client_name":"$name","redirect_uris":["$redirect"]}"""))!!
        assertEquals(201, r.status)
        return json(r)["client_id"]!!.jsonPrimitive.content
    }

    private fun authorize(oauth: RemoteOAuth, client: String, code: String, action: String = "allow") = oauth.handle(req("POST", RemoteOAuth.AUTHORIZE,
        form("client_id" to client, "redirect_uri" to redirect, "response_type" to "code", "code_challenge" to RemoteOAuth.s256(verifier),
            "code_challenge_method" to "S256", "state" to "st", "code" to code, "action" to action)))!!

    private fun exchange(oauth: RemoteOAuth, client: String, code: String, v: String = verifier) = oauth.handle(req("POST", RemoteOAuth.TOKEN,
        form("grant_type" to "authorization_code", "client_id" to client, "code" to code, "redirect_uri" to redirect, "code_verifier" to v)))!!

    @Test fun fullFlowGivesATokenThePhoneAcceptsLikeItsOwn() {
        val oauth = server()
        val meta = json(oauth.handle(req("GET", RemoteOAuth.SERVER_METADATA))!!)
        assertEquals(base, meta["issuer"]!!.jsonPrimitive.content)
        assertEquals("$base/oauth/token", meta["token_endpoint"]!!.jsonPrimitive.content)
        assertEquals("$base/mcp", json(oauth.handle(req("GET", "${RemoteOAuth.RESOURCE_METADATA}/mcp"))!!)["resource"]!!.jsonPrimitive.content)

        val client = register(oauth)
        val page = oauth.handle(req("GET", RemoteOAuth.AUTHORIZE, query = form("client_id" to client, "redirect_uri" to redirect,
            "response_type" to "code", "code_challenge" to RemoteOAuth.s256(verifier), "code_challenge_method" to "S256"),
            headers = mapOf("accept-language" to "zh-CN,zh;q=0.9")))!!
        assertEquals(200, page.status)
        assertTrue(page.body.toString(Charsets.UTF_8).contains("允许「Claude」使用你手机上的 Galaxy"))
        assertTrue(page.body.toString(Charsets.UTF_8).contains("<b>claude.ai</b>"))

        val shown = oauth.code.value
        val ok = authorize(oauth, client, shown)
        assertEquals(302, ok.status)
        val back = query(ok.headers.getValue("Location"))
        assertEquals("st", back["state"]); assertEquals(base, back["iss"])
        assertNotEquals("code changes once used", shown, oauth.code.value)

        assertEquals("PKCE checked", 400, exchange(oauth, client, back.getValue("code"), "b".repeat(50)).status)
        // 换失败也把授权码用掉了,要重新授权
        val again = query(authorize(oauth, client, oauth.code.value).headers.getValue("Location")).getValue("code")
        val tokens = json(exchange(oauth, client, again))
        assertEquals("code is single use", 400, exchange(oauth, client, again).status)
        val access = tokens["access_token"]!!.jsonPrimitive.content
        val refresh = tokens["refresh_token"]!!.jsonPrimitive.content

        val access2 = RemoteAccess(token = { "lan-token" }, oauth = oauth)
        val pass = access2.check(req("POST", "/mcp", headers = mapOf("authorization" to "Bearer $access")))
        // 和令牌同一个归属,另带上是哪个授权过的客户端(外部入口按它接这个 AI 最近的对话、标「经 Claude」)
        val granted = oauth.clients.value.single()
        assertEquals(RemoteAccess.Verdict.Pass(RemoteOwnership.NETWORK, RemoteOAuth.ClientRef(granted.id, "Claude")), pass)
        assertEquals(listOf("Claude"), oauth.clients.value.map { it.name })
        assertEquals("claude.ai", oauth.clients.value.single().host)
        assertEquals("persisted across restarts", 1, server().clients.value.size)

        // 续期:新的一对令牌,旧刷新令牌立即作废
        val renewed = oauth.handle(req("POST", RemoteOAuth.TOKEN, form("grant_type" to "refresh_token", "client_id" to client, "refresh_token" to refresh)))!!
        assertEquals(200, renewed.status)
        assertEquals(400, oauth.handle(req("POST", RemoteOAuth.TOKEN, form("grant_type" to "refresh_token", "client_id" to client, "refresh_token" to refresh)))!!.status)
        val access3 = json(renewed)["access_token"]!!.jsonPrimitive.content
        assertTrue(oauth.accepts(access3))

        // 过期
        now += RemoteOAuth.ACCESS_TTL + 1
        assertFalse(oauth.accepts(access3))
        now -= RemoteOAuth.ACCESS_TTL + 1

        oauth.remove(client)
        assertFalse(oauth.accepts(access3))
        assertTrue(oauth.clients.value.isEmpty())
    }

    @Test fun wrongCodesLockAndDenyGoesBackWithError() {
        val oauth = server()
        val client = register(oauth)
        repeat(5) { assertEquals(400, authorize(oauth, client, "000000".takeIf { oauth.code.value != it } ?: "111111").status) }
        val locked = authorize(oauth, client, oauth.code.value)
        assertEquals("right code refused while locked", 400, locked.status)
        now += 61_000
        assertEquals(302, authorize(oauth, client, oauth.code.value).status)
        val denied = authorize(oauth, client, "", action = "deny")
        assertEquals("access_denied", query(denied.headers.getValue("Location"))["error"])
    }

    @Test fun badRequestsNeverRedirectAndUnpairedHidesEverything() {
        val oauth = server()
        assertEquals(400, oauth.handle(req("POST", RemoteOAuth.REGISTER, """{"redirect_uris":["http://evil.example/cb"]}"""))!!.status)
        assertEquals(201, oauth.handle(req("POST", RemoteOAuth.REGISTER, """{"redirect_uris":["http://127.0.0.1:3334/callback"]}"""))!!.status)
        val client = register(oauth)
        val wrongRedirect = oauth.handle(req("GET", RemoteOAuth.AUTHORIZE, query = form("client_id" to client, "redirect_uri" to "https://evil.example/cb",
            "response_type" to "code", "code_challenge" to RemoteOAuth.s256(verifier), "code_challenge_method" to "S256")))!!
        assertEquals(400, wrongRedirect.status)
        assertNull(wrongRedirect.headers["Location"])
        val plain = oauth.handle(req("GET", RemoteOAuth.AUTHORIZE, query = form("client_id" to client, "response_type" to "code",
            "code_challenge" to RemoteOAuth.s256(verifier), "code_challenge_method" to "plain")))!!
        assertEquals(400, plain.status)

        assertNull("not an OAuth path", oauth.handle(req("POST", "/mcp")))
        val unpaired = server(issuer = null)
        assertEquals(404, unpaired.handle(req("GET", RemoteOAuth.SERVER_METADATA))!!.status)
        assertEquals("Bearer", unpaired.challenge())
        assertEquals("Bearer resource_metadata=\"$base/.well-known/oauth-protected-resource\"", oauth.challenge())
        val denied = RemoteAccess(token = { "lan" }, oauth = oauth).check(req("POST", "/mcp"))
        assertEquals(oauth.challenge(), (denied as RemoteAccess.Verdict.Reject).headers["WWW-Authenticate"])
    }

    @Test fun consentPageSaysWhereTheCodeIsShownOnThePhone() {
        val oauth = server()
        val client = register(oauth)
        fun page(lang: String) = oauth.handle(req("GET", RemoteOAuth.AUTHORIZE, query = form("client_id" to client, "redirect_uri" to redirect,
            "response_type" to "code", "code_challenge" to RemoteOAuth.s256(verifier), "code_challenge_method" to "S256"),
            headers = mapOf("accept-language" to lang)))!!.body.toString(Charsets.UTF_8)
        // 授权码在「让 AI 用 Mika › 接一个新的 AI」里；「连接电脑」这一页 12-16 起不存在了
        val zh = page("zh-CN,zh;q=0.9")
        assertTrue(zh.contains("设置 › 让 AI 用 Galaxy › 接一个新的 AI"))
        assertFalse(zh.contains("连接电脑"))
        val en = page("en-US,en;q=0.9")
        assertTrue(en.contains("Settings › Use from other AIs › Connect a new AI"))
        assertFalse(en.contains("Connect a computer"))
    }
}
