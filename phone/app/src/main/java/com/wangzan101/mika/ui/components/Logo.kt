package com.wangzan101.mika.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.ui.theme.LogoImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Mika 的标志:圆角方块里的图标画。圆角默认按边长的 0.28(36dp 约 10,76dp 约 22)。用户换过 logo 就画用户的图。 */
@Composable
fun MikaLogo(size: Dp, modifier: Modifier = Modifier, corner: Dp = size * 0.28f, shape: Shape = RoundedCornerShape(corner)) {
    Image(
        rememberMikaLogoPainter(), contentDescription = null,
        modifier.size(size).clip(shape),
        contentScale = ContentScale.Crop,
    )
}

/** 此刻的 logo:用户在设置里换过就是那张图,否则是原 logo。换图或恢复默认时当场跟着变。关于页不用它,始终原 logo。 */
@Composable
fun rememberMikaLogoPainter(): Painter {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val version by remember(flags) { flags.logoVersionChanges() }.collectAsState(flags.logoVersion())
    val image by produceState(LogoImage.cachedFor(version), version) {
        value = withContext(Dispatchers.IO) { LogoImage.load(context, version) }
    }
    val fallback = painterResource(R.drawable.mika_launcher_art)
    val custom = image ?: return fallback
    return remember(custom) { BitmapPainter(custom) }
}

/**
 * 超椭圆(|x|^5 + |y|^5 = 1):曲率连续变化,角比普通圆角饱满、边更挺,和系统图标一个语言。
 * 侧栏刊头的 logo 用它;用户换成自己的图也裁成这个形状。
 */
object SquircleShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val rx = size.width / 2
        val ry = size.height / 2
        val steps = 96
        for (i in 0 until steps) {
            val t = 2 * Math.PI * i / steps
            val c = cos(t)
            val s = sin(t)
            val x = rx + rx * sign(c) * abs(c).pow(2.0 / 5)
            val y = ry + ry * sign(s) * abs(s).pow(2.0 / 5)
            if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
        }
        path.close()
        return Outline.Generic(path)
    }
}
