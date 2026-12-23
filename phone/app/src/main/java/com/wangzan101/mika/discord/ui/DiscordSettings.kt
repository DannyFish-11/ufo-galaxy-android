package com.wangzan101.mika.discord.ui

import android.content.Intent
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.ui.components.MikaTextField
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ui.ChannelDetails
import com.wangzan101.mika.channel.ui.ChannelGroupMentionSection
import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordAuthException
import com.wangzan101.mika.core.cap.discord.DiscordBotIdentity
import com.wangzan101.mika.channel.ChannelConnectionState
import com.wangzan101.mika.discord.DiscordPairingSession
import com.wangzan101.mika.discord.DiscordRuntime
import com.wangzan101.mika.ui.QrCodeImage
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiscordEntryStatus(runtime: DiscordRuntime): String {
    val account by runtime.account.collectAsState()
    val state by runtime.state.collectAsState()
    return when {
        account == null -> stringResource(R.string.discord_entry_unbound)
        state is ChannelConnectionState.NeedsBinding -> stringResource(R.string.discord_entry_auth_failed)
        !account!!.enabled -> stringResource(R.string.discord_entry_paused)
        state is ChannelConnectionState.Connected -> stringResource(R.string.discord_entry_connected)
        state is ChannelConnectionState.Failed -> stringResource(R.string.discord_entry_network_error)
        else -> stringResource(R.string.discord_entry_reconnecting)
    }
}

@Composable
fun DiscordSettingsScreen(
    runtime: DiscordRuntime,
    onBack: () -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val account by runtime.account.collectAsState()
    val state by runtime.state.collectAsState()

    var rawToken by rememberSaveable { mutableStateOf("") }
    var showToken by rememberSaveable { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifyError by remember { mutableStateOf<String?>(null) }
    var verifiedBot by remember { mutableStateOf<DiscordBotIdentity?>(null) }
    var pairing by remember { mutableStateOf<DiscordPairingSession?>(null) }
    var pairingError by remember { mutableStateOf<String?>(null) }
    var confirmUnbind by remember { mutableStateOf(false) }
    var sendingTest by remember { mutableStateOf(false) }

    val confirmedMsg = stringResource(R.string.discord_pair_confirmed_reply)

    LaunchedEffect(pairing, verifiedBot) {
        val currentPairing = pairing ?: return@LaunchedEffect
        val bot = verifiedBot ?: return@LaunchedEffect
        pairingError = null
        try {
            runtime.awaitPairing(rawToken, bot, currentPairing.code, confirmedMsg)
            pairing = null
            verifiedBot = null
            rawToken = ""
            Toast.makeText(context, context.getString(R.string.discord_pair_success), Toast.LENGTH_SHORT).show()
        } catch (e: CancellationException) {
            throw e
        } catch (_: DiscordAuthException) {
            pairing = null
            pairingError = context.getString(R.string.discord_error_invalid_token)
        } catch (e: Exception) {
            pairing = null
            pairingError = e.message ?: context.getString(R.string.discord_error_pairing_failed)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pairing = null
            verifiedBot = null
        }
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(context, context.getString(R.string.discord_open_link_failed), Toast.LENGTH_SHORT).show()
        }
    }

    PageScaffold(
        title = stringResource(R.string.discord_title),
        onBack = {
            pairing = null
            verifiedBot = null
            onBack()
        },
    ) {

        val bound = account
        if (bound == null) {
            if (verifiedBot == null || pairing == null) {
                GroupLabel(stringResource(R.string.discord_step1_title))
                GroupCard {
                    ListRow(
                        icon = MikaIcons.Plus,
                        title = stringResource(R.string.discord_step1_item1_title),
                        subtitle = stringResource(R.string.discord_step1_item1_sub),
                        first = true,
                        onClick = { openUrl(DiscordApi.DEVELOPER_PORTAL_URL) },
                    ) {
                        MikaButton(
                            stringResource(R.string.discord_open_short),
                            onClick = { openUrl(DiscordApi.DEVELOPER_PORTAL_URL) },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = MikaIcons.Key,
                        title = stringResource(R.string.discord_step1_item3_title),
                        subtitle = stringResource(R.string.discord_step1_item3_sub),
                    )
                }

                GroupLabel(stringResource(R.string.discord_token_label))
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MikaTextField(
                            value = rawToken,
                            onValueChange = {
                                rawToken = it
                                verifyError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.discord_token_label)) },
                            placeholder = { Text(stringResource(R.string.discord_token_placeholder)) },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    TextButton(onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            rawToken = pasted.trim()
                                            verifyError = null
                                        }
                                    }) { Text(stringResource(R.string.discord_paste)) }
                                    TextButton(onClick = { showToken = !showToken }) {
                                        Text(stringResource(if (showToken) R.string.hide else R.string.show))
                                    }
                                }
                            },
                        )
                        verifyError?.let { err ->
                            Text(err, style = MikaType.Caption, color = c.bad)
                        }
                        pairingError?.let { err ->
                            Text(err, style = MikaType.Caption, color = c.bad)
                        }
                        MikaButton(
                            text = stringResource(if (verifying) R.string.discord_verifying else R.string.discord_verify_token),
                            enabled = !verifying && rawToken.isNotBlank(),
                            onClick = {
                                val cleaned = DiscordApi.sanitizeToken(rawToken)
                                if (!DiscordApi.isValidTokenFormat(cleaned)) {
                                    verifyError = context.getString(R.string.discord_error_token_format)
                                    return@MikaButton
                                }
                                verifying = true
                                verifyError = null
                                pairingError = null
                                scope.launch {
                                    try {
                                        val identity = runtime.verifyBotToken(cleaned)
                                        verifiedBot = identity
                                        pairing = runtime.generatePairingSession(identity)
                                    } catch (_: DiscordAuthException) {
                                        verifyError = context.getString(R.string.discord_error_invalid_token)
                                    } catch (e: Exception) {
                                        verifyError = e.message ?: context.getString(R.string.discord_error_verify_failed)
                                    } finally {
                                        verifying = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                val bot = verifiedBot!!
                val session = pairing!!
                GroupLabel(stringResource(R.string.discord_step2_title))
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            stringResource(R.string.discord_bot_verified, bot.user.displayLabel()),
                            style = MikaType.Body,
                            color = c.ink,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        QrCodeImage(
                            content = session.inviteUrl,
                            description = stringResource(R.string.discord_qr_desc),
                            modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth(0.55f),
                        )
                        Text(
                            ChannelPairing.command(session.code),
                            style = MikaType.Title.copy(fontFamily = FontFamily.Monospace),
                            color = c.ink,
                        )
                    }
                    Hairline(start = 16.dp)
                    ListRow(
                        icon = MikaIcons.Plus,
                        title = stringResource(R.string.discord_pair_step1_title),
                        subtitle = stringResource(R.string.discord_pair_step1_sub),
                        first = true,
                        onClick = { openUrl(session.inviteUrl) },
                    ) {
                        MikaButton(
                            stringResource(R.string.discord_add_bot_short),
                            onClick = { openUrl(session.inviteUrl) },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = MikaIcons.Copy,
                        title = stringResource(R.string.discord_pair_step2_title),
                        subtitle = ChannelPairing.command(session.code),
                        onClick = {
                            clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                            Toast.makeText(context, context.getString(R.string.discord_code_copied), Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        MikaButton(
                            stringResource(R.string.chat_copy),
                            onClick = {
                                clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                                Toast.makeText(context, context.getString(R.string.discord_code_copied), Toast.LENGTH_SHORT).show()
                            },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = MikaIcons.Message,
                        title = stringResource(R.string.discord_pair_step3_title),
                        subtitle = stringResource(R.string.discord_pair_step3_sub),
                        onClick = {
                            clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                            openUrl(session.dmUrl)
                        },
                    ) {
                        MikaButton(
                            stringResource(R.string.discord_open_dm_short),
                            onClick = {
                                clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                                openUrl(session.dmUrl)
                            },
                            kind = ButtonKind.Primary,
                            size = ButtonSize.Small,
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                stringResource(R.string.discord_waiting_pair),
                                style = MikaType.Caption,
                                color = c.ink3,
                            )
                        }
                        TextButton(
                            onClick = {
                                pairing = null
                                verifiedBot = null
                            },
                        ) {
                            Text(stringResource(R.string.discord_change_token))
                        }
                    }
                }
            }
        } else {
            val (statusTitle, statusBody, statusTone) = when (state) {
                is ChannelConnectionState.Connected -> Triple(
                    stringResource(R.string.discord_status_connected),
                    stringResource(R.string.discord_status_connected_detail, bound.botDisplayName.ifBlank { "@${bound.botUsername}" }),
                    TileTone.Ok,
                )
                is ChannelConnectionState.NeedsBinding -> Triple(
                    stringResource(R.string.discord_status_auth_failed),
                    stringResource(R.string.discord_error_invalid_token),
                    TileTone.Bad,
                )
                is ChannelConnectionState.Off -> Triple(
                    stringResource(R.string.discord_status_paused),
                    stringResource(R.string.discord_status_paused_detail),
                    TileTone.Neutral,
                )
                is ChannelConnectionState.Failed -> Triple(
                    stringResource(R.string.discord_status_network_error),
                    stringResource(R.string.discord_status_network_error_detail),
                    TileTone.Warn,
                )
                else -> Triple(
                    stringResource(R.string.discord_status_connecting),
                    stringResource(R.string.discord_status_connecting_detail),
                    TileTone.Accent,
                )
            }

            StateCard(
                icon = if (state is ChannelConnectionState.Connected) MikaIcons.Check else MikaIcons.Exclaim,
                title = statusTitle,
                subtitle = statusBody,
                tone = statusTone,
            )

            if (state is ChannelConnectionState.NeedsBinding) {
                MikaButton(stringResource(R.string.discord_open_portal), { openUrl(DiscordApi.DEVELOPER_PORTAL_URL) }, Modifier.fillMaxWidth().padding(bottom = 12.dp), kind = ButtonKind.Secondary)
            }

            GroupLabel(stringResource(R.string.discord_account_section))
            GroupCard {
                ListRow(
                    icon = MikaIcons.Spark,
                    title = stringResource(R.string.discord_bot_label),
                    detail = bound.botDisplayName.ifBlank { "@${bound.botUsername}" },
                    first = true,
                    onClick = { openUrl(DiscordApi.dmProfileUrl(bound.botUserId)) },
                )
                ListRow(
                    icon = MikaIcons.Message,
                    title = stringResource(R.string.discord_owner_label),
                    detail = bound.ownerUsername.ifBlank { bound.ownerUserId },
                )
                ListRow(
                    icon = MikaIcons.Message,
                    title = stringResource(R.string.discord_receive_title),
                    onClick = {
                        val target = !bound.enabled
                        scope.launch {
                            withContext(Dispatchers.IO) { runtime.setEnabled(target) }
                        }
                    },
                ) {
                    MikaSwitch(
                        checked = bound.enabled,
                        onCheckedChange = { target ->
                            scope.launch {
                                withContext(Dispatchers.IO) { runtime.setEnabled(target) }
                            }
                        },
                    )
                }
            }

            GroupLabel(stringResource(R.string.discord_actions_section))
            GroupCard {
                ListRow(
                    icon = MikaIcons.Message,
                    title = stringResource(if (sendingTest) R.string.discord_sending_test else R.string.discord_send_test),
                    first = true,
                    onClick = if (!sendingTest && bound.enabled) ({
                        sendingTest = true
                        val testText = context.getString(R.string.discord_test_message)
                        scope.launch {
                            try {
                                runtime.sendTestMessage(testText)
                                Toast.makeText(context, context.getString(R.string.discord_test_sent), Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    e.message ?: context.getString(R.string.discord_test_failed),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } finally {
                                sendingTest = false
                            }
                        }
                    }) else null,
                )
                ListRow(
                    icon = MikaIcons.Refresh,
                    title = stringResource(R.string.discord_open_bot_dm),
                    onClick = { openUrl(DiscordApi.dmProfileUrl(bound.botUserId)) },
                )
                ListRow(
                    icon = MikaIcons.Exclaim,
                    title = stringResource(R.string.discord_unbind),
                    titleColor = c.bad,
                    onClick = { confirmUnbind = true },
                )
            }

            val groupPolicy by runtime.groupPolicy.collectAsState()
            ChannelGroupMentionSection(
                policy = groupPolicy,
                onPolicyChange = { next ->
                    scope.launch { withContext(Dispatchers.IO) { runtime.setGroupPolicy(next) } }
                },
                setupSteps = listOf(
                    stringResource(R.string.discord_group_step1_title) to stringResource(R.string.discord_group_step1_sub),
                    stringResource(R.string.discord_group_step2_title) to stringResource(R.string.discord_group_step2_sub),
                    stringResource(R.string.discord_group_step3_title) to stringResource(R.string.discord_group_step3_sub),
                ),
            )
        }

        val supported = stringResource(R.string.discord_supported)
        ChannelDetails(
            listOf(stringResource(R.string.discord_footer), stringResource(R.string.discord_pair_why)),
            stringResource(R.string.discord_capabilities_title),
            listOf(R.string.discord_cap_text, R.string.discord_cap_images, R.string.discord_cap_long_replies, R.string.discord_cap_phone).map { stringResource(it) to supported },
        )
    }

    if (confirmUnbind) {
        MikaDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(stringResource(R.string.discord_unbind)) },
            text = { Text(stringResource(R.string.discord_unbind_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUnbind = false
                        scope.launch {
                            withContext(Dispatchers.IO) { runtime.unbind() }
                        }
                    },
                ) { Text(stringResource(R.string.discord_unbind), color = c.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
