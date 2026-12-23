package com.wangzan101.mika.settings.ui.models

import android.net.Uri
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import com.wangzan101.mika.ui.components.MikaDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.core.model.ApiKeyText
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderKeySites
import com.wangzan101.mika.settings.ProviderPresets
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.SelectChip
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.openInBrowser

/** 自定义接口的「接口类型」一行:四种接口,一行放不下时折到下一行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KindRow(f: AddForm, setKind: (ProviderConfig.Kind) -> Unit) {
    val c = MikaTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(ModelSetupCopy.KIND, Modifier.padding(end = 12.dp), style = MikaType.Body, color = c.ink)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ProviderConfig.Kind.withApiKey.forEach { k -> SelectChip(ModelsCopy.kindLabel(k), f.kind == k, { setKind(k) }, small = true) }
        }
    }
}

/** Cloudflare 的 Account ID:地址里要带它,所以填它代替填地址。 */
@Composable
internal fun AccountIdField(f: AddForm, setAccountId: (String) -> Unit) {
    val c = MikaTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.model_setup_account_id), style = MikaType.Body, color = c.ink, modifier = Modifier.padding(bottom = 6.dp))
        Box(Modifier.fillMaxWidth().background(c.fill, MikaShapes.Button).padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (f.accountId.isEmpty()) {
                Text(stringResource(R.string.model_setup_account_id_placeholder), style = MikaType.Body, color = c.ink3)
            }
            androidx.compose.foundation.text.BasicTextField(
                value = f.accountId,
                onValueChange = setAccountId,
                modifier = Modifier.fillMaxWidth().testTag("setup-account-id"),
                singleLine = true,
                textStyle = MikaType.Body.copy(color = c.ink, fontFamily = FontFamily.Monospace),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            )
        }
    }
}

/** API Key 一栏:多行大框(多把 Key 换行或逗号分开),显示 / 隐藏,下面是识别结果;[keySite] 时再给这家申请 Key 的链接。 */
@Composable
internal fun ApiKeyField(f: AddForm, setApiKey: (String) -> Unit, topHairline: Boolean, keySite: Boolean = true) {
    val c = MikaTheme.colors
    var showKey by remember { mutableStateOf(false) }
    val parsedKeys = remember(f.apiKey) { com.wangzan101.mika.core.model.KeyPoolManager.shared.parseKeys(f.apiKey) }
    val poolActive = parsedKeys.size > 1
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 2.dp)
    ) {
        if (topHairline) Hairline(start = 0.dp)
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                ModelSetupCopy.API_KEY,
                style = MikaType.Body, color = c.ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (showKey) stringResource(R.string.hide) else stringResource(R.string.show),
                Modifier.clickable { showKey = !showKey }.padding(start = 8.dp),
                fontSize = 13.sp, color = c.ink,
            )
        }
        // Large text area for single or multi-key paste
        Box(
            Modifier
                .fillMaxWidth()
                .background(c.fill, MikaShapes.Button)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            if (f.apiKey.isEmpty()) {
                Text(
                    if (f.keyRequired) ModelSetupCopy.KEY_POOL_HINT
                    else ModelSetupCopy.KEY_OPTIONAL,
                    style = MikaType.Body, color = c.ink3, lineHeight = 20.sp,
                )
            }
            androidx.compose.foundation.text.BasicTextField(
                value = f.apiKey,
                onValueChange = { raw ->
                    val accepted = com.wangzan101.mika.core.model.ApiKeyText.accept(raw)
                    setApiKey(accepted.text)
                },
                modifier = Modifier.fillMaxWidth().testTag("setup-api-key"),
                minLines = 2,
                maxLines = 5,
                textStyle = MikaType.Body.copy(
                    color = c.ink,
                    fontFamily = if (!showKey) null else androidx.compose.ui.text.font.FontFamily.Monospace,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None
                                       else androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
        }
        // Live pool feedback
        when {
            poolActive -> Text(
                KeyPoolCopy.detectedSetup(parsedKeys.size),
                Modifier.padding(top = 6.dp).testTag("setup-key-notice"),
                style = MikaType.Caption, color = c.ok,
            )
            f.keyNotice == com.wangzan101.mika.core.model.ApiKeyText.Notice.IllegalCharacters -> Text(
                ModelSetupCopy.KEY_ILLEGAL,
                Modifier.padding(top = 6.dp).testTag("setup-key-notice-illegal"),
                style = MikaType.Caption, color = c.bad,
            )
            f.keyNotice == com.wangzan101.mika.core.model.ApiKeyText.Notice.InvisibleRemoved -> Text(
                ModelSetupCopy.KEY_INVISIBLE_REMOVED,
                Modifier.padding(top = 6.dp).testTag("setup-key-notice"),
                style = MikaType.Caption, color = c.ink2,
            )
            f.apiKey.isNotBlank() -> Text(
                stringResource(R.string.model_key_one_ready),
                Modifier.padding(top = 6.dp),
                style = MikaType.Caption, color = c.ok,
            )
        }
        // 按地址认得出服务商时,给官方 Key 申请页的直达链接;认不出不显示
        if (keySite) ProviderKeySites.forBaseUrl(f.baseUrl)?.let { url ->
            val context = LocalContext.current
            Text(
                ModelSetupCopy.KEY_WEBSITE,
                Modifier.padding(top = 6.dp).clickable { openInBrowser(context, url) }.testTag("setup-key-website"),
                style = MikaType.Caption, color = c.ink,
            )
        }
        Spacer(Modifier.height(10.dp))
    }
}

/**
 * API Key 这一栏下面的一句:零宽被去掉时用次要文字色,换行或其它放不进请求头的字符用错误色。
 * 和表单上其它 [FooterNote] 同一套字号。
 */
@Composable
internal fun ApiKeyNoticeNote(notice: ApiKeyText.Notice, tag: String = "setup-key-notice") {
    val c = MikaTheme.colors
    when (notice) {
        ApiKeyText.Notice.None -> Unit
        ApiKeyText.Notice.InvisibleRemoved ->
            FooterNote(ModelSetupCopy.KEY_INVISIBLE_REMOVED, Modifier.testTag(tag), color = c.ink2)
        ApiKeyText.Notice.IllegalCharacters ->
            FooterNote(ModelSetupCopy.KEY_ILLEGAL, Modifier.testTag("$tag-illegal"), color = c.bad)
    }
}

/** 自定义填的是某家的官方地址:建议改用那家的预设(不拦着),接口类型对不上时一并说;点一下就换过去,Key 留着。 */
@Composable
internal fun PresetSuggestion(f: AddForm, label: String, onUse: () -> Unit) {
    val c = MikaTheme.colors
    FooterNote(ModelSetupCopy.presetSuggestion(f), Modifier.padding(top = 2.dp).testTag("setup-preset-hint"), color = c.warn)
    Text(
        ModelSetupCopy.usePreset(label),
        Modifier.padding(start = 16.dp, bottom = 12.dp).clickable(onClick = onUse).testTag("setup-use-preset").padding(vertical = 4.dp),
        style = MikaType.Label, color = c.ink,
    )
}
