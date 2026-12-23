package com.wangzan101.mika.telegram.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ui.ChannelDetails
import com.wangzan101.mika.channel.ui.ChannelGroupMentionSection
import com.wangzan101.mika.core.cap.telegram.TelegramApi
import com.wangzan101.mika.core.cap.telegram.TelegramBotInfo
import com.wangzan101.mika.channel.ChannelConnectionState
import com.wangzan101.mika.telegram.TelegramRuntime
import com.wangzan101.mika.ui.QrCodeImage
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaCard
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TelegramEntryStatus(state: ChannelConnectionState, bound: Boolean) {
    val (text, tone) = when (state) {
        ChannelConnectionState.Connected -> R.string.telegram_status_connected to PillTone.Ok
        ChannelConnectionState.Connecting -> R.string.telegram_status_connecting to PillTone.Accent
        ChannelConnectionState.Off -> R.string.telegram_status_paused to PillTone.Neutral
        is ChannelConnectionState.Failed -> R.string.telegram_status_failed to PillTone.Warn
        ChannelConnectionState.NeedsBinding -> if (bound) {
            R.string.telegram_status_rebind to PillTone.Warn
        } else {
            R.string.telegram_status_disconnected to PillTone.Neutral
        }
    }
    StatusPill(stringResource(text), tone)
}

private data class PairingSession(
    val token: String,
    val bot: TelegramBotInfo,
    val code: String,
) {
    val deepLink: String get() = "https://t.me/${bot.username}?start=$code"
}

@Composable
fun TelegramSettingsScreen(runtime: TelegramRuntime, onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by runtime.state.collectAsState()
    val scope = rememberCoroutineScope()
    val c = MikaTheme.colors

    var account by remember { mutableStateOf(runtime.store.account()) }
    var tokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf<PairingSession?>(null) }
    var pairingJob by remember { mutableStateOf<Job?>(null) }
    var setupError by remember { mutableStateOf<String?>(null) }
    var actionBusy by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var confirmUnbind by remember { mutableStateOf(false) }

    val welcomeText = stringResource(R.string.telegram_pair_welcome)
    val invalidTokenText = stringResource(R.string.telegram_token_invalid)
    val verifyFailedText = stringResource(R.string.telegram_verify_failed)
    val pairFailedText = stringResource(R.string.telegram_pair_failed)
    val testMessageText = stringResource(R.string.telegram_test_message)
    val testOkText = stringResource(R.string.telegram_test_ok)
    val actionFailedText = stringResource(R.string.telegram_action_failed)

    LaunchedEffect(state) {
        account = runtime.store.account()
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        pairingJob = null
        pairing = null
        verifying = false
        setupError = null
    }

    DisposableEffect(Unit) {
        onDispose { pairingJob?.cancel() }
    }

    fun startVerificationAndPairing() {
        if (verifying || pairingJob != null) return
        val cleaned = TelegramApi.sanitizeToken(tokenInput)
        if (!TelegramApi.isValidTokenFormat(cleaned)) {
            setupError = invalidTokenText
            return
        }
        verifying = true
        setupError = null
        actionFeedback = null
        scope.launch {
            try {
                val bot = runtime.verifyBotToken(cleaned)
                if (bot.username.isBlank()) {
                    setupError = verifyFailedText
                    verifying = false
                    return@launch
                }
                val code = runtime.generatePairCode()
                val session = PairingSession(cleaned, bot, code)
                pairing = session
                verifying = false
                pairingJob = scope.launch {
                    try {
                        val paired = runtime.awaitPairing(cleaned, bot, code, welcomeText)
                        account = paired
                        tokenInput = ""
                        pairing = null
                        pairingJob = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        setupError = e.message?.takeIf { it.isNotBlank() } ?: pairFailedText
                        pairing = null
                        pairingJob = null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setupError = e.message?.takeIf { it.isNotBlank() } ?: verifyFailedText
                verifying = false
            }
        }
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    val bound = account != null

    PageScaffold(stringResource(R.string.telegram_title), onBack, Modifier.imePadding()) {

        val (statusTitle, statusSub, statusIcon, statusTone) = when (val s = state) {
            ChannelConnectionState.Connected -> Quad(
                stringResource(R.string.telegram_state_connected),
                account?.let { "@${it.botUsername}" }.orEmpty(),
                MikaIcons.Check,
                TileTone.Ok,
            )
            ChannelConnectionState.Connecting -> Quad(
                stringResource(R.string.telegram_state_connecting),
                stringResource(R.string.telegram_state_connecting_sub),
                MikaIcons.Refresh,
                TileTone.Accent,
            )
            ChannelConnectionState.Off -> Quad(
                stringResource(R.string.telegram_state_paused),
                stringResource(R.string.telegram_state_paused_sub),
                MikaIcons.Chats,
                TileTone.Neutral,
            )
            is ChannelConnectionState.Failed -> Quad(
                stringResource(R.string.telegram_state_failed),
                s.message,
                MikaIcons.Exclaim,
                TileTone.Warn,
            )
            ChannelConnectionState.NeedsBinding -> Quad(
                stringResource(R.string.telegram_state_unbound),
                "",
                MikaIcons.Chats,
                TileTone.Neutral,
            )
        }
        StateCard(statusIcon, statusTitle, statusSub, statusTone)

        val currentPairing = pairing
        if (currentPairing != null) {
            GroupLabel(stringResource(R.string.telegram_pair_step2_label))
            MikaCard(Modifier.padding(bottom = 12.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StatusPill("@${currentPairing.bot.username}", PillTone.Ok)
                    Spacer(Modifier.height(12.dp))
                    QrCodeImage(
                        currentPairing.deepLink,
                        stringResource(R.string.telegram_pair_qr_hint),
                        Modifier.size(216.dp).testTag("telegram-qr"),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.telegram_pair_qr_hint),
                        style = MikaType.Hint,
                        color = c.ink2,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    MikaButton(
                        stringResource(R.string.telegram_open_in_telegram),
                        onClick = { openUrl(currentPairing.deepLink) },
                        modifier = Modifier.fillMaxWidth().testTag("telegram-open-pair"),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MikaButton(
                            stringResource(R.string.telegram_copy_pair_link),
                            onClick = {
                                clipboard.setText(AnnotatedString(currentPairing.deepLink))
                                actionFeedback = currentPairing.deepLink to true
                            },
                            modifier = Modifier.weight(1f),
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                        MikaButton(
                            stringResource(R.string.cancel),
                            onClick = ::cancelPairing,
                            modifier = Modifier.weight(1f),
                            kind = ButtonKind.Secondary,
                            size = ButtonSize.Small,
                        )
                    }
                }
            }
        } else if (!bound) {
            GroupLabel(stringResource(R.string.telegram_setup_guide_label))
            GroupCard {
                val openBotFather = {
                    clipboard.setText(AnnotatedString("/newbot"))
                    openUrl("https://t.me/BotFather")
                }
                ListRow(
                    MikaIcons.Plus,
                    stringResource(R.string.telegram_step1_title),
                    subtitle = stringResource(R.string.telegram_step1_sub),
                    first = true,
                    onClick = openBotFather,
                ) {
                    MikaButton(
                        stringResource(R.string.telegram_open_botfather),
                        onClick = openBotFather,
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("telegram-open-botfather"),
                    )
                }
                ListRow(
                    MikaIcons.Key,
                    stringResource(R.string.telegram_step2_title),
                    subtitle = stringResource(R.string.telegram_step2_sub),
                )
            }

            GroupLabel(stringResource(R.string.telegram_token_label))
            GroupCard {
                InputRow(
                    label = stringResource(R.string.telegram_bot_token),
                    value = tokenInput,
                    onChange = { tokenInput = it; setupError = null },
                    placeholder = "123456789:ABCdef...",
                    first = true,
                    secret = !showToken,
                    keyboard = KeyboardType.Ascii,
                    modifier = Modifier.testTag("telegram-token-input"),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = {
                            clipboard.getText()?.text?.let { pasted ->
                                tokenInput = pasted.trim()
                                setupError = null
                            }
                        }) { Text(stringResource(R.string.telegram_paste)) }
                        TextButton(onClick = { showToken = !showToken }) {
                            Text(stringResource(if (showToken) R.string.hide else R.string.show))
                        }
                    }
                }
            }

            setupError?.let { FooterNote(it, Modifier.testTag("telegram-setup-error"), color = c.bad) }

            MikaButton(
                stringResource(if (verifying) R.string.telegram_verifying else R.string.telegram_verify_and_pair),
                onClick = ::startVerificationAndPairing,
                modifier = Modifier.fillMaxWidth().testTag("telegram-verify-pair"),
                enabled = !verifying && tokenInput.isNotBlank(),
            )
        } else {
            val boundAccount = account!!
            GroupLabel(stringResource(R.string.telegram_connection))
            GroupCard {
                val receiving = state !is ChannelConnectionState.Off && state !is ChannelConnectionState.NeedsBinding
                ListRow(
                    MikaIcons.Message,
                    stringResource(R.string.telegram_receive),
                    first = true,
                    onClick = if (actionBusy) null else ({
                        val target = !receiving
                        actionBusy = true
                        actionFeedback = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { runtime.setEnabled(target) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                actionFeedback = actionFailedText to false
                            } finally {
                                actionBusy = false
                            }
                        }
                    }),
                ) {
                    MikaSwitch(receiving, null, Modifier.testTag("telegram-enabled"), enabled = !actionBusy)
                }
                ListRow(MikaIcons.Spark, stringResource(R.string.telegram_bot_label)) {
                    RowValue("@${boundAccount.botUsername}")
                }
                ListRow(MikaIcons.Chats, stringResource(R.string.telegram_owner_label)) {
                    val ownerText = boundAccount.ownerUsername?.let { "@$it" }
                        ?: boundAccount.ownerDisplayName
                        ?: boundAccount.ownerUserId.toString()
                    RowValue(ownerText)
                }
                Hairline(start = 16.dp)
                RowActions(Modifier.padding(top = 12.dp)) {
                    MikaButton(
                        stringResource(R.string.telegram_test_send),
                        onClick = {
                            if (actionBusy) return@MikaButton
                            actionBusy = true
                            actionFeedback = null
                            scope.launch {
                                try {
                                    runtime.sendTestMessage(testMessageText)
                                    actionFeedback = testOkText to true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionFeedback = (e.message ?: actionFailedText) to false
                                } finally {
                                    actionBusy = false
                                }
                            }
                        },
                        size = ButtonSize.Small,
                        kind = ButtonKind.Tonal,
                        enabled = !actionBusy,
                        modifier = Modifier.testTag("telegram-test-send"),
                    )
                    MikaButton(
                        stringResource(R.string.telegram_open_bot_chat),
                        onClick = { openUrl("https://t.me/${boundAccount.botUsername}") },
                        size = ButtonSize.Small,
                        kind = ButtonKind.Tonal,
                    )
                }
            }

            TextButton(
                onClick = { confirmUnbind = true },
                modifier = Modifier.fillMaxWidth().testTag("telegram-unbind"),
                enabled = !actionBusy,
            ) {
                Text(stringResource(R.string.telegram_unbind), color = c.bad)
            }

            val groupPolicy by runtime.groupPolicy.collectAsState()
            ChannelGroupMentionSection(
                policy = groupPolicy,
                onPolicyChange = { next ->
                    scope.launch { withContext(Dispatchers.IO) { runtime.setGroupPolicy(next) } }
                },
                setupSteps = listOf(
                    stringResource(R.string.telegram_group_step1_title) to stringResource(R.string.telegram_group_step1_sub),
                    stringResource(R.string.telegram_group_step2_title) to stringResource(R.string.telegram_group_step2_sub),
                    stringResource(R.string.telegram_group_step3_title) to stringResource(R.string.telegram_group_step3_sub),
                ),
                enabled = !actionBusy,
            )
        }

        actionFeedback?.let { (msg, ok) ->
            FooterNote(msg, color = if (ok) c.ok else c.bad)
        }

        val supported = stringResource(R.string.telegram_supported)
        ChannelDetails(
            listOf(
                stringResource(R.string.telegram_setup_guide_note),
                stringResource(R.string.telegram_token_privacy_note),
                stringResource(R.string.telegram_footer),
                stringResource(R.string.telegram_group_admin_alt),
            ),
            stringResource(R.string.telegram_capabilities),
            listOf(
                R.string.telegram_cap_text, R.string.telegram_cap_images, R.string.telegram_cap_long_replies, R.string.telegram_cap_phone,
            ).map { stringResource(it) to supported },
        )
    }

    if (confirmUnbind) {
        MikaDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(stringResource(R.string.telegram_unbind)) },
            text = { Text(stringResource(R.string.telegram_unbind_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = false
                    if (actionBusy) return@TextButton
                    actionBusy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { runtime.unbind() }
                            account = null
                            actionFeedback = null
                        } finally {
                            actionBusy = false
                        }
                    }
                }) { Text(stringResource(R.string.telegram_unbind), color = c.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
