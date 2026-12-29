package com.wangzan101.mika.capsule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ui.AttachCopy
import com.wangzan101.mika.chat.ui.PendingTray
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme

/** 让开了的发送框:说给哪段对话([chat]),当时写到、挑到哪了([ui])。 */
internal class AsideBar(val chat: CardView.Chat, val ui: CardInputUi)

/** 从系统界面里挑的是哪一种。 */
enum class PickKind { Camera, Album, Files }

/**
 * 从侧键拉出来的就这一条:「＋」、打字、说话、发送,和对话页的输入栏一个样子(黑圆钮、白箭头)。
 * 说的是用户此刻所在的那段对话;以前的话、办事的过程不在这里看,点回答的那一句或打开 Mika 去看。
 * 点「＋」在上面多出一排:拍照、照片、文件、此刻这一屏;挑好的也排在上面,随下一句一起发。
 * [onTalk] 为 null 时没有话筒(语音输入设成了不用);[onStop] 不为 null 时有一句还没回完,没写字时发送键是停止。
 */
@Composable
internal fun SayBar(
    hint: String,
    ui: CardInputUi,
    actions: CardActions,
    onStop: (() -> Unit)?,
    onTalk: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    var adding by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(26.dp)
    Column(
        modifier.testTag("capsule-say-bar").padding(CapsuleShadowRoom).widthIn(max = 460.dp).fillMaxWidth().glass(c, shape, need = false).padding(6.dp),
    ) {
        if (adding) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            fun then(act: () -> Unit): () -> Unit = { adding = false; act() }
            AddKey(MikaIcons.PhotoCamera, AttachCopy.CAMERA, "capsule-add-camera", then { actions.pick(PickKind.Camera) })
            AddKey(MikaIcons.Photo, AttachCopy.ALBUM, "capsule-add-album", then { actions.pick(PickKind.Album) })
            AddKey(MikaIcons.Paperclip, AttachCopy.FILES, "capsule-add-files", then { actions.pick(PickKind.Files) })
            AddKey(MikaIcons.Camera, tr(R.string.capsule_arc_ask_screen), "capsule-add-screen", then(actions::captureScreen))
        }
        ui.screen?.let { ScreenChip(it, actions::dropScreen) }
        if (ui.files.isNotEmpty()) PendingTray(ui.files, actions::dropFile, onOpen = actions::openFile)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundKey(MikaIcons.Plus, AttachCopy.ADD, "capsule-add") { adding = !adding }
            FieldText(hint, ui, actions, Modifier.weight(1f).padding(horizontal = 4.dp))
            onTalk?.let { RoundKey(MikaIcons.Mic, tr(R.string.capsule_voice_talk), "capsule-mic", onClick = it) }
            if (onStop != null && !ui.canSend) RoundKey(MikaIcons.Stop, CardCopy.STOP, "capsule-stop", icon = 26, onClick = onStop)
            else RoundKey(
                MikaIcons.Up, CardCopy.SEND, "capsule-send", enabled = ui.canSend,
                back = if (ui.canSend) c.ink else c.neutralSoft, tint = if (ui.canSend) c.bg else c.ink3, onClick = actions::send,
            )
        }
    }
}

@Composable
private fun RoundKey(
    image: ImageVector, label: String, tag: String, enabled: Boolean = true, icon: Int = 20,
    back: Color = Color.Transparent, tint: Color = MikaTheme.colors.ink, onClick: () -> Unit,
) = Box(
    Modifier.testTag(tag).size(MikaSize.IconButton).clip(CircleShape).background(back)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
) { Icon(image, null, Modifier.size(icon.dp), tint = tint) }

@Composable
private fun RowScope.AddKey(image: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Column(
        Modifier.weight(1f).testTag(tag).clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .heightIn(min = 60.dp).padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(image, null, Modifier.size(22.dp), tint = c.ink)
        Text(label, style = Sub, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
