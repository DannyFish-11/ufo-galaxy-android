package com.wangzan101.mika.miniapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.miniapp.MiniAppShortcuts
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一个小应用的图标(侧栏、列表页、对话里的卡片共用):当前版本有 icon.png 就用它,没有时是黑底(深色模式白底)上名字的第一个字。
 * 图标在后台读;[version] 变了(存了新版本)重读。
 */
@Composable
fun MiniAppIcon(id: String, name: String, version: Int, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, id, version) {
        value = withContext(Dispatchers.IO) { MiniAppShortcuts.icon(MiniApps.get(context).store, id)?.asImageBitmap() }
    }
    val c = MikaTheme.colors
    val shape = RoundedCornerShape(size * 0.28f)
    Box(modifier.size(size).clip(shape).background(c.ink), contentAlignment = Alignment.Center) {
        val img = image
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(MiniAppShortcuts.letter(name), color = c.surface, style = TextStyle(fontSize = (size.value * 0.42f).sp))
    }
}

/** 列表页、侧栏里图标默认的大小。 */
val MiniAppIconSize = 44.dp
