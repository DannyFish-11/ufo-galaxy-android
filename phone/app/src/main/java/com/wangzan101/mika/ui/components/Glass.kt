package com.wangzan101.mika.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.ui.theme.MikaColors
import com.wangzan101.mika.ui.theme.MikaTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * 一块玻璃的全部质感参数。blur 单位 dp，tint 是罩层覆盖度 0..1，
 * refraction / dispersion / saturation / rim 留给 hero 折射（见 UpdateGlassSurface 的 shader）。
 */
@Stable
data class GlassMaterial(
    val blur: Float,
    val tint: Float,
    val refraction: Float = 0f,
    val dispersion: Float = 0f,
    val saturation: Float = 1.3f,
    val rim: Float = 0f,
    val specular: Float = 0.4f,
    /** 折射透镜的圆角半径(dp)，要和 [shape] 的圆角一致，边缘折射才贴边。 */
    val radius: Float = 0f,
    /** 折射的亮度增益。 */
    val brightness: Float = 1f,
    /** 深色下折射的底色。 */
    val darkBackdrop: Color = Color(0xFF172C29),
)

/** 输入栏 / 底栏 / 浮钮。 */
val GlassBarMaterial = GlassMaterial(blur = 22f, tint = 0.55f, specular = 0.35f)

/** 小玻璃块、胶囊、按钮。 */
val GlassSurfaceMaterial = GlassMaterial(blur = 26f, tint = 0.5f, specular = 0.5f)

/** 卡片 / 分组面板：更实一点，保证文字可读。 */
val GlassPanelMaterial = GlassMaterial(blur = 24f, tint = 0.62f, specular = 0.4f)

/** hero 面（状态卡、对话框）：真折射 + 色散。radius 16 对齐 MikaShapes.Card。 */
val GlassHeroMaterial = GlassMaterial(
    blur = 12f, tint = 0.42f, refraction = 1.35f, dispersion = 0.18f, saturation = 1.45f, rim = 24f, specular = 0.5f,
    radius = 16f, brightness = 1.08f, darkBackdrop = Color(0xFF16161A),
)

/**
 * 一块玻璃共用的 Haze 状态。屏幕根处 `remember { HazeState() }` 后用
 * `CompositionLocalProvider(LocalGlassHaze provides it)` 提供，背景内容加 `.hazeSource(it)`；
 * [MikaGlass] 自动就近取它，不用每个玻璃面都传 backdrop。
 */
val LocalGlassHaze = staticCompositionLocalOf<HazeState?> { null }

/**
 * hero 折射用的背景层。PageBackground 把页面底记进 [GlassBackdrop] 后用它提供，
 * [MikaGlass] 的 Hero 材料就近取它做折射；不折射的面不受影响。
 */
val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/**
 * 统一的玻璃面：Haze 背景模糊 + 罩层 + 镜面高光边 + 顶部辉光 + 悬浮阴影 + 按压回弹。
 * [haze] 显式传哪块玻璃源；不传就用 [LocalGlassHaze]（主题根提供、PageBackground 记源）。
 * 两者都没有（或系统 < Android 12，Haze 自动退回）时退回实色底，永不出白盒。
 * [backdrop] 显式传折射背景；不传就用 [LocalGlassBackdrop]。[material.refraction] > 0 且
 * 有背景、系统 ≥ Android 13 时用真折射 + 色散，否则退回模糊。
 */
@Composable
fun MikaGlass(
    shape: Shape,
    material: GlassMaterial,
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    backdrop: GlassBackdrop? = null,
    interaction: InteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val effectiveHaze = haze ?: LocalGlassHaze.current
    val effectiveBackdrop = backdrop ?: LocalGlassBackdrop.current
    val c = MikaTheme.colors
    val dark = c.isDark
    val pressed = if (interaction != null) interaction.collectIsPressedAsState().value else false
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 600f),
        label = "mika-glass-press",
    )

    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(
                14.dp, shape, clip = false,
                ambientColor = Color.Black.copy(alpha = if (dark) 0.5f else 0.06f),
                spotColor = Color.Black.copy(alpha = if (dark) 0.6f else 0.16f),
            ),
    ) {
        if (material.refraction > 0f && effectiveBackdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RefractionSurface(effectiveBackdrop, material, shape, c, content)
        } else {
            Box(Modifier.glassSurface(effectiveHaze, c, material, shape), content = content)
        }
    }
}

/**
 * 玻璃的视觉层：裁剪 + 模糊（或实色底）+ 顶部辉光 + 镜面高光边。
 * [MikaGlass] 和 [cardSurface] 共用，保证整 app 玻璃出自同一台引擎。
 */
internal fun Modifier.glassSurface(haze: HazeState?, c: MikaColors, material: GlassMaterial, shape: Shape): Modifier = composed {
    val dark = c.isDark
    val style = remember(c.bg, c.surface, dark, material) {
        HazeStyle(
            backgroundColor = c.bg,
            tints = listOf(HazeTint(if (dark) c.surface.copy(alpha = material.tint) else Color.White.copy(alpha = material.tint))),
            blurRadius = material.blur.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(if (dark) c.surface.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)),
        )
    }
    this
        .clip(shape)
        .then(if (haze != null) Modifier.hazeEffect(haze, style) else Modifier.background(if (dark) c.surface else c.glass))
        .drawBehind {
            val glow = Color.White.copy(alpha = if (dark) 0.10f else material.specular)
            drawRect(
                Brush.radialGradient(
                    listOf(glow, Color.Transparent),
                    center = Offset(size.width * 0.28f, -size.height * 0.1f),
                    radius = maxOf(size.width * 0.6f, size.height),
                ),
            )
        }
        .then(if (dark) Modifier.border(1.dp, darkEdgeBrush(), shape) else Modifier.border(0.5.dp, lightEdgeBrush(), shape))
}

/**
 * hero 面的真折射：把 [GlassBackdrop] 记下的背景用 RuntimeShader 折射 + 色散（Android 13+），
 * 再盖罩层和顶部辉光。结构对齐 UpdateGlassSurface。
 */
@Composable
private fun RefractionSurface(
    backdrop: GlassBackdrop,
    material: GlassMaterial,
    shape: Shape,
    c: MikaColors,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = c.isDark
    val base = if (dark) material.darkBackdrop else Color(0xFFF1F1F4)
    val tint = if (dark) Color(0xFF0C1028) else Color.White
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .clip(shape)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .border(if (dark) 1.dp else 0.5.dp, if (dark) darkEdgeBrush() else lightEdgeBrush(), shape),
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    renderEffect = if (size.width > 0f && size.height > 0f) {
                        refractedEffect(material, size.width, size.height, density, base, dark)
                    } else null
                    clip = true
                }
                .drawBehind {
                    val delta = backdrop.origin - origin
                    translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
                },
        )
        Box(Modifier.matchParentSize().background(tint.copy(alpha = material.tint)))
        Box(
            Modifier.matchParentSize().drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.23f), Color.Transparent),
                        center = Offset.Zero,
                        radius = size.width * 0.82f,
                    ),
                )
            },
        )
        content()
    }
}

@RequiresApi(33)
private fun refractedEffect(
    material: GlassMaterial,
    width: Float,
    height: Float,
    density: Float,
    base: Color,
    dark: Boolean,
): androidx.compose.ui.graphics.RenderEffect {
    val shader = RuntimeShader(GLASS_SHADER).apply {
        setFloatUniform("extent", width, height)
        setFloatUniform("lens", material.radius * density, material.rim * density, material.refraction, material.dispersion)
        setFloatUniform("filter", material.saturation, material.brightness)
        setFloatUniform("backdropTone", base.red, base.green, base.blue, if (dark) 0.095f else 0.12f)
    }
    val refraction = RenderEffect.createRuntimeShaderEffect(shader, "image")
    val blur = material.blur * density
    return RenderEffect.createChainEffect(
        refraction,
        RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.CLAMP),
    ).asComposeRenderEffect()
}

/** 浅色玻璃的描边:一圈均匀的浅灰细线,在白底上给玻璃分界;本体保持白。 */
private fun lightEdgeBrush(): Brush = SolidColor(Color.Black.copy(alpha = 0.12f))

private fun darkEdgeBrush(): Brush = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.32f),
    0.4f to Color.White.copy(alpha = 0.06f),
    0.65f to Color.White.copy(alpha = 0.02f),
    1f to Color.White.copy(alpha = 0.22f),
)
