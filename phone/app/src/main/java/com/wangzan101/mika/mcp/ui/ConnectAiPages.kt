package com.wangzan101.mika.mcp.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.remote.OAuthClientInfo
import com.wangzan101.mika.core.remote.RelayState
import com.wangzan101.mika.core.remote.RemoteTransport
import com.wangzan101.mika.core.remote.TokenClientInfo
import com.wangzan101.mika.core.remote.TokenClients
import com.wangzan101.mika.core.remote.TokenKind
import com.wangzan101.mika.chat.ConversationSummary
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.conversationTime
import com.wangzan101.mika.core.remote.TailscaleNode
import com.wangzan101.mika.mcp.McpRuntime
import com.wangzan101.mika.mcp.McpServerState
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/*
 * 「让 AI 用 Mika」各页。别的 AI 都经 MCP 连 Mika,路默认是远程连接(Tailscale),别的路(USB、Wi-Fi、自建网关)收在「其他连接方式」。
 * 一层一页:主页顶上一行是远程连接(就绪时一行,要处理时换成说明卡),下面「接一个新的 AI」「和 Mika 的对话」,
 * 再下面已接入的 AI 一个一行(名字后面的小标签是接入方式),点进去是它自己那页;最底下「其他连接方式」。
 * 这里只是展示和用户动作回调,连法、鉴权都在 McpRuntime,页面不碰。
 */

/** 页内的几页;主页之外都从主页点进去,返回一层一层回来。 */
internal enum class ConnectPage { Home, Remote, Ai, Conversations, Add, Other, Gateway, Cli }

/** 一份只读的页面快照。 */
internal data class ConnectAiUi(
    val server: McpServerState,
    val usb: Boolean,
    val wifi: Boolean,
    val port: Int,
    val addresses: List<String> = emptyList(),
    /** 下一次复制要发出去的令牌(复制连接说明、请求头、配置、命令行时才算数,复制完换一个)。 */
    val token: String? = null,
    /** 远程用 Tailscale(这台手机带了它、没改用自建网关);否则远程是自建网关。 */
    val tailscaleMode: Boolean = true,
    /** 点过「登录 Tailscale」、还没退出。 */
    val tailscaleOn: Boolean = false,
    val tailscale: TailscaleNode.State = TailscaleNode.State.Off,
    val relayPaired: Boolean = false,
    val relayEnabled: Boolean = false,
    val relayState: RelayState = RelayState.Off,
    /** 远程的公网地址(不带结尾斜杠),还没有时为空。 */
    val publicBase: String? = null,
    /** 经授权接入的 AI(网页版 AI 走授权码那一路)。 */
    val clients: List<OAuthClientInfo> = emptyList(),
    /** 凭令牌连进来过的 AI(MCP、命令行),最近用过的在前。 */
    val tokenClients: List<TokenClientInfo> = emptyList(),
    val code: String = "",
    /** 「和 Mika 的对话」有几段。 */
    val conversations: Int = 0,
    /** 接入的 AI 交来的对话(新的在前),单个 AI 那页按名字挑出它的。 */
    val conversationList: List<ConversationSummary> = emptyList(),
    /** 点开的是哪个 AI([ConnectedAi.key])。 */
    val selected: String? = null,
    /** 「发一段话」复制的那段说明。 */
    val prompt: String = "",
) {
    /** 已接入的 AI:经授权码的和凭令牌的放一起,最近用过的在前。 */
    val ais: List<ConnectedAi> get() = (clients.map {
        ConnectedAi("oauth:${it.id}", it.name, RemoteTransport.Relay, ConnectHow.Code, it.host.takeIf { h -> h.isNotEmpty() }, it.approvedAt, it.lastUsedAt)
    } + tokenClients.map {
        val how = when (it.kind) {
            TokenKind.Usb -> ConnectHow.Usb
            TokenKind.Shared -> ConnectHow.Shared
            TokenKind.Own -> when (it.source) {
                TokenClients.FROM_HEADER -> ConnectHow.Header
                TokenClients.FROM_CONFIG -> ConnectHow.Config
                TokenClients.FROM_CLI -> ConnectHow.Cli
                else -> ConnectHow.Message
            }
        }
        ConnectedAi("token:${it.id}", it.name, it.via, how, null, it.firstAt, it.lastAt)
    }).sortedByDescending { it.lastAt ?: it.firstAt }
    val aiCount: Int get() = clients.size + tokenClients.size
    /** 点开的那个 AI;已移除时为 null。 */
    val selectedAi: ConnectedAi? get() = selected?.let { k -> ais.firstOrNull { it.key == k } }
    val remoteOn: Boolean get() = if (tailscaleMode) tailscaleOn else relayPaired && relayEnabled
    val remoteReady: Boolean get() = remoteOn && (if (tailscaleMode) tailscale is TailscaleNode.State.Ready else relayState == RelayState.Online)
    /** 远程就绪时别的 AI 连的地址。 */
    val remoteMcp: String? get() = publicBase?.takeIf { remoteReady }?.let { it.trimEnd('/') + "/mcp" }
    val local: Boolean get() = usb || wifi
    private val localFailure: String? get() = (server as? McpServerState.Failed)?.message?.takeIf { local }
    /** 只在身边时的地址:USB 是本机回环(电脑上 adb forward 过来),Wi-Fi 是第一个本机地址。 */
    val localMcp: String? get() = when {
        wifi -> addresses.firstOrNull()?.let { McpRuntime.url(it, port) }
        usb -> McpRuntime.url("127.0.0.1", port)
        else -> null
    }
    /** 「填配置」用的地址:远程就绪用远程,否则开了 Wi-Fi 用本机地址;USB 要先在电脑上转端口,不给。 */
    val configUrl: String? get() = remoteMcp ?: if (wifi) addresses.firstOrNull()?.let { McpRuntime.url(it, port) } else null
    /** 「发一段话」复制出去的说明里有没有地址:远程就绪时才有;没开远程时只有令牌(McpScreen 拼说明用的是同一个条件)。 */
    val setupMessageHasAddress: Boolean get() = remoteMcp != null

    /** 主页顶上那张卡说什么。 */
    val hero: ConnectHero get() {
        val ts = tailscale
        return when {
            remoteReady -> ConnectHero.Ready(remoteMcp!!, (ts as? TailscaleNode.State.Ready)?.user.takeIf { tailscaleMode })
            remoteOn && tailscaleMode -> when (ts) {
                is TailscaleNode.State.Login -> ConnectHero.Login(ts.url)
                is TailscaleNode.State.Funnel -> ConnectHero.Funnel(ts.user, ts.url)
                is TailscaleNode.State.Failed -> ConnectHero.TailscaleFailed
                else -> ConnectHero.Starting
            }
            remoteOn -> ConnectHero.Gateway(relayState)
            localFailure != null -> ConnectHero.LocalFailed(localFailure!!)
            local -> ConnectHero.Local(localMcp.takeIf { server is McpServerState.Listening })
            else -> ConnectHero.Off
        }
    }
}

/** 怎么接进来的:授权码、复制的连接说明 / 请求头 / 配置 / 命令行令牌、以前共用的令牌、数据线。 */
internal enum class ConnectHow { Code, Message, Header, Config, Cli, Shared, Usb }

/** 「已接入的 AI」里的一个。[key] 是 `oauth:编号` 或 `token:编号`;[name] 是它报的名字(凭令牌的没报时为空)。 */
internal data class ConnectedAi(
    val key: String, val name: String, val via: RemoteTransport, val how: ConnectHow, val host: String?,
    val firstAt: Long, val lastAt: Long?,
) {
    /** 经数据线的拔线就断,不在这移除;别的都能单个移除。 */
    val removable: Boolean get() = how != ConnectHow.Usb
}

internal sealed interface ConnectHero {
    /** 远程就绪;[user] 是 Tailscale 账号(用自建网关时为空)。 */
    data class Ready(val address: String, val user: String?) : ConnectHero
    data object Starting : ConnectHero
    data class Login(val url: String) : ConnectHero
    data class Funnel(val user: String, val url: String) : ConnectHero
    data object TailscaleFailed : ConnectHero
    /** 用自建网关、开着但还没连上。 */
    data class Gateway(val state: RelayState) : ConnectHero
    /** 远程没开,只开了 USB 或 Wi-Fi;地址为空时还在开。 */
    data class Local(val address: String?) : ConnectHero
    data class LocalFailed(val message: String) : ConnectHero
    data object Off : ConnectHero
}

/** 页面上的用户动作。 */
internal class ConnectActions(
    val go: (ConnectPage) -> Unit = {},
    val home: () -> Unit = {},
    val copy: (String) -> Unit = {},
    val openUrl: (String) -> Unit = {},
    val startTailscale: () -> Unit = {},
    val cancelTailscale: () -> Unit = {},
    val logoutTailscale: () -> Unit = {},
    val usb: (Boolean) -> Unit = {},
    val wifi: (Boolean) -> Unit = {},
    val fixPort: () -> Unit = {},
    val copyConfig: () -> Unit = {},
    /** 刚把带令牌的东西复制出去了:把那个令牌记下来([TokenClients] 的来源),换一个新的备着。 */
    val issue: (String) -> Unit = {},
    val newCode: () -> Unit = {},
    val openAi: (String) -> Unit = {},
    /** 移除一个 AI([ConnectedAi.key])。 */
    val removeAi: (String) -> Unit = {},
    val openConversation: ((String) -> Unit)? = null,
    val openDocs: () -> Unit = {},
)

/** 页标题。 */
@Composable
internal fun ConnectPage.title(): String = stringResource(when (this) {
    ConnectPage.Home -> R.string.mcp_title
    ConnectPage.Remote -> R.string.mcp_relay_row
    ConnectPage.Ai -> R.string.connect_ais
    ConnectPage.Conversations -> R.string.mcp_external_title
    ConnectPage.Add -> R.string.connect_add
    ConnectPage.Other -> R.string.connect_other
    ConnectPage.Gateway -> R.string.connect_gateway
    ConnectPage.Cli -> R.string.connect_cli
})

// ---- 主页 ----

@Composable
internal fun ColumnScope.ConnectHome(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false, now: Long = System.currentTimeMillis()) {
    Hero(ui, a, busy)
    val ais = ui.ais
    // 还没开好(登录、开公网这几步)又没有 AI 时,整页只有上面那张引导卡
    val setup = ui.hero.let { it is ConnectHero.Off || it is ConnectHero.Login || it is ConnectHero.Funnel || it is ConnectHero.Starting }
    if (!setup || ais.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GroupCard {
            ListRow(MikaIcons.Plus, stringResource(R.string.connect_add), stringResource(R.string.connect_add_sub), first = true,
                onClick = { a.go(ConnectPage.Add) }, modifier = Modifier.testTag("connect-add")) { RowChevron() }
        }
        if (ais.isNotEmpty() || ui.conversations > 0) {
            Spacer(Modifier.height(12.dp))
            GroupCard {
                ListRow(MikaIcons.ListChecks, stringResource(R.string.mcp_external_title), first = true,
                    onClick = { a.go(ConnectPage.Conversations) }, modifier = Modifier.testTag("external-conversations-open")) {
                    if (ui.conversations > 0) RowValue(stringResource(R.string.mcp_external_count, ui.conversations))
                    RowChevron()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        GroupLabel(stringResource(R.string.connect_ais))
        GroupCard(Modifier.testTag("connect-ais")) {
            if (ais.isEmpty()) ListRow(null, stringResource(R.string.connect_ais_empty), first = true)
            ais.forEachIndexed { i, ai ->
                val time = ai.lastAt?.let { stringResource(R.string.relay_web_used, ago(it, now)) }
                    ?: stringResource(R.string.relay_web_approved, ago(ai.firstAt, now))
                ListRow(null, aiLabel(ai), time, first = i == 0, titleMaxLines = 1, titleTag = viaTag(ai.via),
                    onClick = { a.openAi(ai.key) }, modifier = Modifier.testTag("connect-ai-$i")) { RowChevron() }
            }
        }
        if (ais.isNotEmpty()) FooterNote(stringResource(R.string.connect_ais_foot))
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(MikaIcons.Link, stringResource(R.string.connect_other), stringResource(R.string.connect_other_sub), first = true,
            onClick = { a.go(ConnectPage.Other) }, modifier = Modifier.testTag("connect-other")) { RowChevron() }
    }
}

/** 多久以前:一分钟以内写「刚刚」,不写「0 分钟前」。 */
@Composable
private fun ago(t: Long, now: Long): String =
    if (now - t < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.connect_just_now)
    else DateUtils.getRelativeTimeSpanString(t, now, DateUtils.MINUTE_IN_MILLIS).toString()

/** 名字后面的小标签:经哪条路接进来的。 */
@Composable
private fun viaTag(via: RemoteTransport): String = when (via) {
    RemoteTransport.Relay -> stringResource(R.string.connect_tag_remote)
    RemoteTransport.Network -> "Wi-Fi"
    RemoteTransport.Usb -> "USB"
}

/** 列表和单个 AI 那页的标题:经授权码的用它登记的名字,凭令牌的把报的名字换成人认得的写法,没报的写「没报名字的 AI」。 */
@Composable
internal fun aiLabel(ai: ConnectedAi): String = when {
    ai.how == ConnectHow.Code -> ai.name
    ai.name.isEmpty() -> stringResource(R.string.connect_unnamed)
    else -> clientLabel(ai.name)
}

@Composable
private fun Hero(ui: ConnectAiUi, a: ConnectActions, busy: Boolean) {
    val h = ui.hero
    val open = if (ui.tailscaleMode) a.startTailscale else ({ a.go(ConnectPage.Gateway) })
    GroupCard(Modifier.testTag("connect-hero")) {
        when (h) {
            // 就绪时只要一行:地址在「接一个新的 AI」里拿,账号、退出在点进去的那页
            is ConnectHero.Ready -> ListRow(MikaIcons.Globe, stringResource(R.string.mcp_relay_row), first = true, tone = TileTone.Ok,
                onClick = { a.go(if (ui.tailscaleMode) ConnectPage.Remote else ConnectPage.Gateway) },
                modifier = Modifier.testTag("connect-remote")) {
                RowValue(stringResource(R.string.connect_ready_value), ValueTone.Ok)
                RowChevron()
            }
            is ConnectHero.Login -> {
                ListRow(MikaIcons.Globe, stringResource(R.string.ts_login_title), first = true, tone = TileTone.Warn)
                HeroBody(stringResource(R.string.ts_login_sub)) {
                    MikaButton(stringResource(R.string.ts_login), { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-login"))
                    Cancel(busy, a.cancelTailscale)
                }
            }
            is ConnectHero.Funnel -> {
                ListRow(MikaIcons.Globe, stringResource(R.string.ts_funnel_pending), first = true, tone = TileTone.Warn)
                HeroBody(stringResource(R.string.ts_funnel_body, h.user)) {
                    if (h.url.isNotEmpty()) MikaButton(stringResource(R.string.ts_funnel), { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-funnel"))
                }
            }
            ConnectHero.Starting -> {
                ListRow(MikaIcons.Globe, stringResource(R.string.ts_starting), first = true)
                HeroBody { Cancel(busy, a.cancelTailscale) }
            }
            ConnectHero.TailscaleFailed -> {
                ListRow(MikaIcons.Globe, stringResource(R.string.ts_failed), stringResource(R.string.connect_down_body), first = true, tone = TileTone.Bad,
                    onClick = { a.go(ConnectPage.Remote) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.Gateway -> {
                ListRow(MikaIcons.Globe, stringResource(relayStatus(h.state)), first = true,
                    tone = if (h.state == RelayState.Unauthorized || h.state == RelayState.Incompatible) TileTone.Bad else TileTone.Neutral,
                    onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.LocalFailed -> {
                ListRow(MikaIcons.Exclaim, stringResource(R.string.mcp_failed, h.message), first = true, tone = TileTone.Bad) {
                    Pill(stringResource(R.string.mcp_change_port), a.fixPort, "connect-fix-port")
                }
            }
            is ConnectHero.Local -> ListRow(MikaIcons.Usb, stringResource(if (h.address == null) R.string.mcp_starting else R.string.connect_local_title),
                stringResource(R.string.connect_local_hint), first = true) {
                Pill(stringResource(R.string.connect_go_open), open, "connect-open-remote", enabled = !busy)
            }
            ConnectHero.Off -> {
                ListRow(MikaIcons.Globe, stringResource(R.string.connect_intro_title), first = true)
                HeroBody(stringResource(if (ui.tailscaleMode) R.string.connect_intro_body else R.string.connect_intro_body_gateway)) {
                    if (ui.tailscaleMode) MikaButton(stringResource(R.string.ts_login_title), a.startTailscale,
                        Modifier.fillMaxWidth().testTag("ts-start"), enabled = !busy)
                    else MikaButton(stringResource(R.string.connect_setup_remote), { a.go(ConnectPage.Gateway) },
                        Modifier.fillMaxWidth().testTag("connect-setup-gateway"))
                }
            }
        }
    }
}

private fun relayStatus(state: RelayState): Int = when (state) {
    RelayState.Online -> R.string.relay_online
    RelayState.Unauthorized -> R.string.relay_unauthorized
    RelayState.Incompatible -> R.string.relay_incompatible
    RelayState.Offline -> R.string.relay_offline
    else -> R.string.relay_connecting
}

@Composable
private fun HeroBody(text: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (text != null) Text(text, style = MikaType.Body, color = MikaTheme.colors.ink2)
        content()
    }
}

@Composable
private fun Cancel(busy: Boolean, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        MikaButton(stringResource(R.string.ts_cancel), onCancel, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = !busy,
            modifier = Modifier.testTag("ts-cancel"))
    }
}

/** 行右边的灰胶囊:点了做一件事(复制、换一个、去打开)。整个「让 AI 用 Mika」只用这一种按钮样子。 */
@Composable
private fun Pill(text: String, onClick: () -> Unit, tag: String? = null, enabled: Boolean = true) {
    MikaButton(text, onClick, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = enabled,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
}

/** 会断开连接的动作:红字。 */
@Composable
private fun Danger(text: String, onClick: () -> Unit, tag: String? = null) {
    Text(text, (if (tag != null) Modifier.testTag(tag) else Modifier).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 6.dp), style = MikaType.Body, color = MikaTheme.colors.bad)
}

/** 一行:可选的标题,下面一个等宽的值(地址、令牌),右边「复制」。 */
@Composable
private fun ValueRow(title: String?, value: String, copy: (String) -> Unit, shown: String = value, tag: String? = null,
                     copyTag: String? = tag?.let { "$it-action" }, enabled: Boolean = true, more: @Composable () -> Unit = {}) {
    val c = MikaTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (title != null) Text(title, style = MikaType.Body, color = c.ink)
            Text(shown, if (tag != null) Modifier.testTag(tag) else Modifier, style = MikaType.Hint, color = c.ink2,
                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.mcp_copy), { copy(value) }, copyTag, enabled)
            more()
        }
    }
}

/** 编号的一步:左边圆圈里的数,做什么,下面是要用的值,右边一个胶囊。不是第一步时上面一条从文字处开始的细线。 */
@Composable
private fun StepRow(n: String?, title: String, first: Boolean = false, value: (@Composable () -> Unit)? = null, action: @Composable () -> Unit) {
    val c = MikaTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().padding(start = if (n != null) 48.dp else 16.dp).height(0.5.dp).background(c.hair))
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            // 没有序号时不留序号位:接法里要复制的几样不分先后
            if (n != null) Box(Modifier.padding(end = 12.dp).size(20.dp).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Text(n, style = MikaType.Hint.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = c.ink2)
            }
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MikaType.Body, color = c.ink)
                value?.invoke()
            }
            action()
        }
    }
}

@Composable
private fun Mono(text: String, tag: String? = null) {
    Text(text, if (tag != null) Modifier.testTag(tag) else Modifier, style = MikaType.Hint, color = MikaTheme.colors.ink2,
        fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private fun masked(token: String) = token.take(6) + "…" + token.takeLast(4)

// ---- 远程连接(Tailscale) ----

@Composable
internal fun ColumnScope.ConnectRemote(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false) {
    var confirm by remember { mutableStateOf(false) }
    val ts = ui.tailscale
    GroupCard {
        when (ts) {
            is TailscaleNode.State.Ready -> {
                ListRow(MikaIcons.Globe, stringResource(R.string.ts_ready_title), stringResource(R.string.ts_ready_sub, ts.user), first = true, tone = TileTone.Ok)
                ListRow(null, stringResource(R.string.connect_mcp_address)) { Mono("${ts.url}/mcp", "ts-address") }
            }
            is TailscaleNode.State.Failed -> ListRow(MikaIcons.Globe, stringResource(R.string.ts_failed), first = true, tone = TileTone.Bad)
            is TailscaleNode.State.Funnel -> ListRow(MikaIcons.Globe, stringResource(R.string.ts_wait_funnel, ts.user), first = true, tone = TileTone.Warn)
            else -> ListRow(MikaIcons.Globe, stringResource(R.string.ts_starting), first = true)
        }
    }
    if (ui.tailscaleOn) {
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(null, stringResource(R.string.ts_logout), first = true, titleColor = MikaTheme.colors.bad,
                onClick = if (busy) null else ({ confirm = true }), modifier = Modifier.testTag("ts-logout"))
        }
        FooterNote(stringResource(R.string.ts_logout_sub))
    }
    if (confirm) MikaDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.ts_logout)) }, text = { Text(stringResource(R.string.ts_logout_body)) },
        confirmButton = { TextButton({ confirm = false; a.logoutTailscale() }) { Text(stringResource(R.string.ts_logout)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } })
}

// ---- 一个 AI ----

/** 它是谁、怎么接的、交来的对话,最下面移除。用以前共用令牌的,移除会连着别的一起断开,先问一句。 */
@Composable
internal fun ColumnScope.ConnectAiDetail(ui: ConnectAiUi, a: ConnectActions, now: Long = System.currentTimeMillis()) {
    val context = LocalContext.current
    val ai = ui.selectedAi ?: run { ListRow(null, stringResource(R.string.connect_ai_gone), first = true); return }
    var confirm by remember { mutableStateOf(false) }
    val date = { t: Long -> DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH) }
    GroupCard(Modifier.testTag("connect-ai-info")) {
        ListRow(null, stringResource(R.string.connect_ai_via), first = true) { RowValue(stringResource(when (ai.via) {
            RemoteTransport.Usb -> R.string.connect_via_usb
            RemoteTransport.Network -> R.string.connect_via_wifi
            RemoteTransport.Relay -> R.string.connect_via_remote
        })) }
        ListRow(null, stringResource(R.string.connect_ai_how)) { RowValue(stringResource(when (ai.how) {
            ConnectHow.Code -> R.string.connect_how_code
            ConnectHow.Message -> R.string.connect_how_message
            ConnectHow.Header -> R.string.connect_how_header
            ConnectHow.Config -> R.string.connect_how_config
            ConnectHow.Cli -> R.string.connect_how_cli
            ConnectHow.Shared -> R.string.connect_how_shared
            ConnectHow.Usb -> R.string.connect_how_usb
        })) }
        ai.host?.let { ListRow(null, stringResource(R.string.connect_ai_from)) { RowValue(it) } }
        ListRow(null, stringResource(R.string.connect_ai_first)) { RowValue(date(ai.firstAt)) }
        ai.lastAt?.let { ListRow(null, stringResource(R.string.connect_ai_last)) {
            RowValue(ago(it, now))
        } }
    }
    val mine = ui.conversationList.filter { it.belongsTo(ai) }
    Spacer(Modifier.height(8.dp))
    GroupLabel(stringResource(R.string.connect_ai_convs))
    GroupCard(Modifier.testTag("connect-ai-convs")) {
        if (mine.isEmpty()) ListRow(null, stringResource(R.string.connect_ai_no_convs), first = true)
        mine.forEachIndexed { i, c ->
            ListRow(null, ChatCopy.plainTitle(c.title), c.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) },
                first = i == 0, titleMaxLines = 1, onClick = a.openConversation?.let { open -> { open(c.id) } },
                modifier = Modifier.testTag("connect-ai-conv-$i"))
        }
    }
    Spacer(Modifier.height(12.dp))
    if (ai.removable) {
        // 用以前共用令牌的不止它一个时,先说清会一起断开
        val sharing = if (ai.how == ConnectHow.Shared) ui.ais.filter { it.how == ConnectHow.Shared && it.key != ai.key } else emptyList()
        val label = aiLabel(ai)
        GroupCard {
            ListRow(null, stringResource(R.string.connect_ai_remove, label), first = true, titleColor = MikaTheme.colors.bad,
                onClick = { if (sharing.isEmpty()) a.removeAi(ai.key) else confirm = true }, modifier = Modifier.testTag("connect-ai-remove"))
        }
        FooterNote(stringResource(R.string.connect_remove_foot))
        if (confirm) {
            val others = sharing.map { aiLabel(it) }.joinToString(stringResource(R.string.connect_list_sep))
            MikaDialog(onDismissRequest = { confirm = false },
                title = { Text(stringResource(R.string.connect_ai_remove, label)) },
                text = { Text(stringResource(R.string.connect_shared_body, others)) },
                confirmButton = { TextButton({ confirm = false; a.removeAi(ai.key) }) { Text(stringResource(R.string.relay_web_remove)) } },
                dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } })
        }
    } else FooterNote(stringResource(R.string.connect_usb_unplug))
}

/** 这段对话是不是这个 AI 交来的:按它报的名字对(经授权码的按登记名);命令行开的对话(`mcp-` 开头)归「命令行」。 */
private fun ConversationSummary.belongsTo(ai: ConnectedAi): Boolean {
    val v = via?.takeIf { it.isNotBlank() }
    if (v == null) return ai.name == "mika-cli" && origin == ConversationSummary.Origin.Computer
    return if (ai.how == ConnectHow.Code) v == ai.name else ai.name.isNotEmpty() && TokenClients.normalize(v) == ai.name
}

// ---- 接一个新的 AI ----

/** 客户端报的名字换成人认得的写法;不认识的原样显示。 */
@Composable
private fun clientLabel(raw: String): String = when (raw.lowercase()) {
    "mika-cli" -> stringResource(R.string.connect_client_cli)
    "claude-code" -> "Claude Code"
    "codex", "codex-mcp-client" -> "Codex"
    "cursor", "cursor-vscode" -> "Cursor"
    else -> raw
}

/**
 * 接一个新的 AI:顶上一段话说能接哪些 AI,下面三种接法三选一(不按产品分:同一个 AI 往往几种都行),按用得多少排:
 * 填地址和令牌、只填网址加授权码、发一段连接说明。块与块之间写「或」,标题前是图标不是序号,读起来不是三步。
 */
@Composable
internal fun ColumnScope.ConnectAdd(ui: ConnectAiUi, a: ConnectActions) {
    val c = MikaTheme.colors
    Text(stringResource(R.string.connect_add_intro), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
        style = MikaType.Hint, color = c.ink2)
    val mcp = ui.remoteMcp
    Way(MikaIcons.Key, stringResource(R.string.connect_way_header), "connect-way-config") {
        val url = ui.configUrl
        val token = ui.token
        if (url != null && token != null) {
            StepRow(null, stringResource(R.string.connect_step_server_url), first = true, value = { Mono(url) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(url) }, "connect-server-url-action")
            }
            StepRow(null, stringResource(R.string.connect_step_header_name), value = { Mono(HEADER) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(HEADER) }, "connect-header-name-action")
            }
            StepRow(null, stringResource(R.string.connect_step_header_value), value = { Mono("Bearer " + masked(token)) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy("Bearer $token"); a.issue(TokenClients.FROM_HEADER) }, "connect-header-value-action")
            }
            OrSeparator(stringResource(R.string.connect_or_config))
            ListRow(null, stringResource(R.string.connect_way_config_field), stringResource(R.string.connect_config_has_all), first = true) {
                Pill(stringResource(R.string.mcp_copy), a.copyConfig, "connect-copy-config-action")
            }
        } else NeedRemote(a)
    }
    WayOr()
    Way(MikaIcons.Link, stringResource(R.string.connect_way_url), "connect-way-url") {
        if (mcp != null) {
            StepRow(null, stringResource(R.string.connect_step_url), first = true, value = { Mono(mcp, "connect-web-address") }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(mcp) }, "connect-web-address-action")
            }
            StepRow(null, stringResource(R.string.connect_step_code), value = {
                Text(ui.code.chunked(3).joinToString(" "), Modifier.testTag("relay-web-code"),
                    style = MikaType.Title.copy(fontSize = 20.sp, letterSpacing = 3.sp), color = c.ink)
            }) { Pill(stringResource(R.string.relay_web_new_code), a.newCode, "relay-web-code-action") }
        } else NeedRemote(a)
    }
    WayOr()
    Way(MikaIcons.Message, stringResource(R.string.connect_way_text), "connect-way-text") {
        StepRow(null, stringResource(R.string.connect_step_message), first = true, value = {
            Text(stringResource(if (ui.setupMessageHasAddress) R.string.connect_text_has_token else R.string.connect_text_token_only),
                style = MikaType.Hint, color = c.ink3)
        }) { Pill(stringResource(R.string.mcp_copy), { a.copy(ui.prompt); a.issue(TokenClients.FROM_MESSAGE) }, "computer-copy-ai-action") }
    }
}

/** 两种接法之间的「或」:换一种接法,不是下一步。 */
@Composable
private fun WayOr() {
    Text(stringResource(R.string.connect_or), Modifier.fillMaxWidth().padding(bottom = 8.dp), style = MikaType.Hint,
        color = MikaTheme.colors.ink3, textAlign = TextAlign.Center)
}

/** 别的 AI 填的请求头名:和 MCP 配置里的一样。 */
private const val HEADER = "Authorization"

/** 「或者」:一段空白,一条中间写字的细线,下面是另一种用法,不像下一步。 */
@Composable
private fun OrSeparator(text: String) {
    val c = MikaTheme.colors
    Box(Modifier.fillMaxWidth().height(6.dp).background(c.fill))
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
        Text(text, Modifier.padding(horizontal = 10.dp), style = MikaType.Hint, color = c.ink3)
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
    }
}

@Composable
private fun NeedRemote(a: ConnectActions) {
    StepRow("!", stringResource(R.string.connect_need_remote), first = true) { Pill(stringResource(R.string.connect_go_open), a.home) }
}

/** 一种接法:图标和接法名(要你做什么),下面每样要复制的一行。 */
@Composable
private fun Way(icon: ImageVector, title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val c = MikaTheme.colors
    GroupCard(Modifier.testTag(tag)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 15.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = c.ink2)
            Text(title, Modifier.padding(start = 10.dp), style = MikaType.BodyStrong, color = c.ink)
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        content()
    }
}

// ---- 其他连接方式 ----

@Composable
internal fun ColumnScope.ConnectOther(ui: ConnectAiUi, a: ConnectActions) {
    GroupLabel(stringResource(R.string.connect_near_group))
    GroupCard(note = if (ui.wifi) stringResource(R.string.mcp_wifi_foot) else null) {
        ListRow(MikaIcons.Usb, stringResource(R.string.mcp_usb_title), stringResource(R.string.mcp_usb_sub), first = true,
            onClick = { a.usb(!ui.usb) }) { MikaSwitch(ui.usb, a.usb, Modifier.testTag("mcp-usb")) }
        ListRow(MikaIcons.Wifi, stringResource(R.string.mcp_network_title), stringResource(R.string.mcp_wifi_sub),
            onClick = { a.wifi(!ui.wifi) }) { MikaSwitch(ui.wifi, a.wifi, Modifier.testTag("mcp-enabled")) }
        (ui.server as? McpServerState.Failed)?.takeIf { ui.local }?.let { f ->
            ListRow(MikaIcons.Exclaim, stringResource(R.string.mcp_failed, f.message), tone = TileTone.Bad) {
                Pill(stringResource(R.string.mcp_change_port), a.fixPort)
            }
        }
        // 开了 Wi-Fi:本机地址列在开关下面,点一下复制
        if (ui.wifi) {
            if (ui.addresses.isEmpty()) ListRow(MikaIcons.Link, stringResource(R.string.mcp_no_address))
            ui.addresses.forEach { address ->
                ValueRow(stringResource(R.string.connect_local_address), "http://$address:${ui.port}", a.copy, tag = "computer-address")
            }
        }
    }
    GroupLabel(stringResource(R.string.connect_far_group))
    GroupCard {
        ListRow(MikaIcons.Cloud, stringResource(R.string.connect_gateway), stringResource(R.string.connect_gateway_sub), first = true,
            onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-gateway")) {
            if (!ui.tailscaleMode && ui.relayPaired) RowValue(stringResource(R.string.connect_in_use))
            RowChevron()
        }
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(MikaIcons.Terminal, stringResource(R.string.connect_cli), stringResource(R.string.connect_cli_sub), first = true,
            onClick = { a.go(ConnectPage.Cli) }, modifier = Modifier.testTag("connect-cli")) { RowChevron() }
    }
}

// ---- 命令行和 Skill ----

@Composable
internal fun ColumnScope.ConnectCli(ui: ConnectAiUi, a: ConnectActions) {
    GroupCard {
        ValueRow(stringResource(R.string.mcp_token), ui.token.orEmpty(), { a.copy(it); a.issue(TokenClients.FROM_CLI) },
            shown = ui.token?.let(::masked) ?: "…", copyTag = "connect-cli-token", enabled = ui.token != null)
        ListRow(null, stringResource(R.string.connect_cli_docs), onClick = a.openDocs,
            modifier = Modifier.testTag("computer-manual")) { RowChevron() }
    }
    FooterNote(stringResource(R.string.connect_cli_body))
}
