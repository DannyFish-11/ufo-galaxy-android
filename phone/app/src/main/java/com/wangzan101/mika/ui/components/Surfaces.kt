package com.wangzan101.mika.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.ui.theme.MikaColors
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.LocalSkinBackdrop
import com.wangzan101.mika.ui.theme.SkinBackdrop
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.wangzan101.mika.ui.theme.rememberSkinBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy

/**
 * 页面底:干净的近白(深色下近黑),不加渐变。
 * 设了背景图片时铺满图片、再盖一层同色遮罩(见 [SkinBackdrop]),卡片和文字照旧。
 */
@Composable
fun PageBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val backdrop = rememberSkinBackdrop()
    val haze = LocalGlassHaze.current
    val glassBackdrop = rememberGlassBackdrop()
    val c = MikaTheme.colors
    // 顶部的环境光:纯黑白的极淡辉光,给纯色底一点明暗层次;无壁纸时画在纯色底上,
    // 有壁纸时壁纸盖在光斑上,不影响壁纸观感。
    val glow = if (c.isDark) Color(0xFF1F1F26) else Color(0xFFE6E6EC)
    // 有没有图都是同一个结构:图是异步读的,换结构会让里面的页面整个重建、丢掉状态。
    // 背景单独一层画在内容下面,并记成玻璃的模糊源:卡片/顶栏就近糊它,后面滚过的内容照旧走各自的 hazeSource。
    // 同一层也记进 glassBackdrop,hero 面用它做真折射。
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize().background(c.bg)
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            0f to glow.copy(alpha = if (c.isDark) 0.5f else 0.4f),
                            0.6f to Color.Transparent,
                            center = Offset(size.width * 0.5f, -size.height * 0.12f),
                            radius = size.width * 1.05f,
                        ),
                    )
                }
                .then(
                    if (backdrop == null) Modifier else Modifier
                        .onGloballyPositioned { backdrop.pageOrigin = it.positionInRoot(); backdrop.pageSize = it.size }
                        .drawBehind { backdrop.draw(this, backdrop.pageOrigin) },
                )
                .then(if (haze != null) Modifier.hazeSource(haze) else Modifier)
                .then(if (glassBackdrop != null) Modifier.glassSource(glassBackdrop) else Modifier),
        )
        CompositionLocalProvider(
            LocalSkinBackdrop provides backdrop,
            LocalGlassBackdrop provides glassBackdrop,
        ) { content() }
    }
}

/**
 * 页面底色:顶栏、输入栏底下的渐隐这些要挡住滚动内容的地方用它。
 * 有背景图片且 [color] 就是页面底色时,照着同一位置画一块页面背景,和页面底连成一片;
 * [fade] 是从透明到页面底色的渐变,有背景图片时当作透明度的遮罩用。
 */
fun Modifier.pageBackground(color: Color, fade: Brush? = null): Modifier = composed {
    val backdrop = LocalSkinBackdrop.current
    if (backdrop == null || color != MikaTheme.colors.bg) return@composed if (fade != null) background(fade) else background(color)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val placed = onGloballyPositioned { origin = it.positionInRoot() }
    if (fade == null) {
        placed.drawBehind { backdrop.draw(this, origin) }
    } else {
        // 先画背景,再按渐变的透明度裁掉:上面透明、下面实
        placed.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                backdrop.draw(this, origin)
                drawRect(fade, blendMode = BlendMode.DstIn)
            }
    }
}

/** 卡片的底:有玻璃源且非简约列表时是磨砂玻璃,否则白底 + 黑 5% 描边 + 极淡阴影(深色下只有描边)。 */
fun Modifier.cardSurface(colors: MikaColors, shape: Shape = MikaShapes.Card): Modifier = composed {
    val haze = LocalGlassHaze.current
    if (haze != null && !LocalPlainList.current) {
        (if (colors.cardShadow.alpha > 0f) {
            Modifier.shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
        } else Modifier)
            .glassSurface(haze, colors, GlassPanelMaterial, shape)
    } else {
        this
            .shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
            .background(colors.surface, shape)
            .border(0.5.dp, colors.edge, shape)
    }
}

/** 悬浮元素的阴影(输入栏、浮在内容上的按钮)。 */
fun Modifier.floatShadow(colors: MikaColors, shape: Shape): Modifier =
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

/** 一张卡片,内容裁在圆角里(行的按压效果不出角)。玻璃化由 [cardSurface] 决定。 */
@Composable
fun MikaCard(modifier: Modifier = Modifier, shape: Shape = if (LocalPlainList.current) PlainCardShape else MikaShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(MikaTheme.colors, shape).clip(shape), content = content)
}

/**
 * 分组卡片:一组 [ListRow]。下面自带 8dp 间距,和下一组的 [GroupLabel](上 6、字高 18、下 8)合起来,两张卡片之间是 40。
 * 行与行的分隔线由行自己画,从文字处开始。
 * [note] 非空时在卡片底部内嵌一条说明带,和卡片圆角、描边融为一体。
 */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalPlainList.current) {
        MikaCard(modifier.padding(bottom = 8.dp)) {
            content()
            if (!note.isNullOrBlank()) AttachedCardNote(note, noteColor)
        }
        return
    }
    // 简约列表:各行(ListRow / RadioRow)的说明收进 CardNotes,和 GroupCard 自己的 note 一起画在卡片底部。
    // 各行是在 SideEffect 里交的,组合到这里时这一帧的还没到:脚注放到测量时再组合,第一帧就在,卡片不会下一帧再长高。
    val notes = remember { CardNotes() }
    MikaCard(modifier.padding(bottom = 8.dp)) {
        CompositionLocalProvider(LocalCardNotes provides notes) {
            content()
        }
        ComposedAfterRows {
            val rowNote = notes.footnote()?.takeIf { it.isNotBlank() }
            val cardNote = note?.takeIf { it.isNotBlank() }
            when {
                rowNote != null && cardNote != null && rowNote != cardNote -> {
                    AttachedCardNote(rowNote)
                    AttachedCardNote(cardNote, noteColor)
                }
                cardNote != null -> AttachedCardNote(cardNote, noteColor)
                rowNote != null -> AttachedCardNote(rowNote)
            }
        }
    }
}

/**
 * 测量时才组合 [content]:这时同一帧前面各行在 SideEffect 里交给 [CardNotes] 的东西都到了。
 * 按各行交上来的东西定的卡片内容放在这里组合,第一帧就是定下来的样子。
 */
@Composable
private fun ComposedAfterRows(content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.layout.SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val p = subcompose(Unit) { Column(Modifier.fillMaxWidth(), content = content) }.single().measure(constraints)
        layout(p.width, p.height) { p.place(0, 0) }
    }
}

@Composable
private fun AttachedCardNote(note: String, color: Color = Color.Unspecified) {
    val c = MikaTheme.colors
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
    Box(
        Modifier.fillMaxWidth()
            .background(c.fill)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(note, style = MikaType.Hint, color = color.takeOrElse { c.ink3 })
    }
}

/**
 * 一张卡片里各行交上来的说明和图标。各行在 SideEffect 里交,同一帧组合的时候还没到齐:
 * 按它们定的东西(脚注、整组图标去留)只在测量、绘制时读(脚注见 [ComposedAfterRows],图标见 [rememberCardIcon]),
 * 不在组合里读,否则第一帧是没交齐时的样子,下一帧再变(图标闪一下、卡片突然长高)。
 */
class CardNotes {
    internal class Note(val title: String, val text: String, val selected: Boolean?)
    internal val items = androidx.compose.runtime.mutableStateMapOf<Any, Note>()
    /** 各行的图标(没有图标记 null)。 */
    internal val icons = androidx.compose.runtime.mutableStateMapOf<Any, Any?>()

    /** 同一组里同一个图标出现三次以上,或有的行有图标有的没有,整组都不放图标:图标只在能帮你区分时出现。 */
    internal val hideIcons: Boolean
        get() {
            val all = icons.values.toList()
            if (all.size < 2) return false
            val shown = all.filterNotNull()
            return shown.isNotEmpty() && (shown.size < all.size || shown.groupingBy { it }.eachCount().values.any { it >= 3 })
        }

    /** 单选组只说选中那项;只有一条就直接说;多条按「标题:说明」逐行列出。 */
    internal fun footnote(): String? {
        val all = items.values.toList()
        if (all.isEmpty()) return null
        all.firstOrNull { it.selected == true }?.let { return it.text }
        if (all.any { it.selected != null }) return null
        if (all.size == 1) return all[0].text
        return all.joinToString("\n") { "${it.title}:${it.text}" }
    }
}

val LocalCardNotes = androidx.compose.runtime.staticCompositionLocalOf<CardNotes?> { null }

/** 把这一行的说明交给所在卡片;不在简约列表的卡片里时返回 false,由行自己显示。 */
@Composable
internal fun rememberCardNote(title: String, note: String?, selected: Boolean? = null): Boolean {
    val sink = LocalCardNotes.current ?: return false
    if (note.isNullOrEmpty()) return true
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.items.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.items[key] = CardNotes.Note(title, note, selected) }
    return true
}

/** 状态卡:左边圆形图标,右边标题和说明。用于页面顶上的总状态;非简约列表时用 hero 折射玻璃。 */
@Composable
fun StateCard(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tone: TileTone = TileTone.Neutral,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = MikaTheme.colors
    val plain = LocalPlainList.current
    val shape = if (plain) PlainCardShape else MikaShapes.Card
    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = tone.colors(c)
            if (plain) {
                // 简约列表:不画圆底;正常状态用正文色,只有要你处理的才上色
                val tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) c.ink else fg
                Icon(icon, null, Modifier.size(22.dp), tint = tint)
            } else Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = fg)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MikaType.BodyStrong, color = c.ink)
                if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MikaType.Caption, color = c.ink3)
            }
            trailing()
        }
    }
    if (plain) {
        MikaCard(modifier.padding(bottom = 12.dp), shape = shape, content = content)
    } else {
        MikaGlass(
            shape = shape,
            material = GlassHeroMaterial,
            modifier = modifier.padding(bottom = 12.dp).fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

/** 页面顶部的说明:一行灰字,和页脚说明同一个样子,不另画底色、图标、竖条。 */
@Composable
fun PageIntro(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
        style = MikaType.Caption,
        color = MikaTheme.colors.ink3,
    )
}

/**
 * 状态横幅:浅色底 + 图标 + 一段文字,默认是红底的出错提示(保存失败、加载失败)。
 * [tone] 换成 [TileTone.Warn] / [TileTone.Ok] 就是提醒和完成。文字可以多行,图标对齐第一行。
 * 出现时读屏会念出来。不自带外边距,放在页面里时由调用方加(通常是 `padding(bottom = 12.dp)`)。
 */
@Composable
fun NoticeBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: TileTone = TileTone.Bad,
    icon: ImageVector = if (tone == TileTone.Ok) MikaIcons.Check else MikaIcons.Exclaim,
) {
    val (bg, fg) = tone.colors(MikaTheme.colors)
    val shape = if (LocalPlainList.current) PlainCardShape else MikaShapes.Card
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(16.dp), tint = fg)
        Text(text, Modifier.weight(1f), style = MikaType.Caption, color = fg)
    }
}

// ---------- 悬浮玻璃 ----------

/** 能做背景模糊(安卓 12 起有 RenderEffect);不能时玻璃退回不透明的卡片底。 */
val GlassBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** 玻璃后面那层内容的画面:内容用 [glassSource] 画进来,[GlassBar] 取它模糊后垫在自己底下。 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

/** 不支持模糊时为 null,[GlassBar] 就用不透明底。 */
@Composable
fun rememberGlassBackdrop(): GlassBackdrop? {
    if (!GlassBlurSupported) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** 把这块内容记成玻璃的背景。玻璃本身不能在这块内容里面。 */
fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this
    else onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

/**
 * 玻璃输入栏的外壳:Haze 背景模糊 + 镜面高光边 + 悬浮阴影,高至少 52。
 * [haze] 为 null(没有玻璃源、或系统 < Android 12)时退回不透明底。
 */
@Composable
fun GlassBar(
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    shape: Shape = MikaShapes.Composer,
    content: @Composable RowScope.() -> Unit,
) {
    MikaGlass(shape = shape, material = GlassBarMaterial, modifier = modifier, haze = haze) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = MikaSize.Composer).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

/**
 * 一小块悬浮磨砂玻璃:背景模糊 + 镜面高光边 + 悬浮阴影,尺寸随内容(顶栏的菜单/标题/新建按钮用)。
 * [haze] 为 null(没有玻璃源、或系统 < Android 12)时退回不透明底。
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    shape: Shape = MikaShapes.Pill,
    content: @Composable BoxScope.() -> Unit,
) {
    MikaGlass(shape = shape, material = GlassSurfaceMaterial, modifier = modifier, haze = haze, content = content)
}

/** 简约列表风格开着:分组是大圆角纯白卡片,图标不垫底块,状态胶囊写成灰字。 */
val LocalPlainList = androidx.compose.runtime.staticCompositionLocalOf { false }

/** 简约列表里分组卡片的圆角。 */
val PlainCardShape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)

/** 设置、AI 电话这类列表页:换成简约列表的配色和样式。 */
@Composable
fun PlainListTheme(content: @Composable () -> Unit) {
    val base = MikaTheme.colors
    val colors = androidx.compose.runtime.remember(base) { base.forPlainList() }
    androidx.compose.runtime.CompositionLocalProvider(
        com.wangzan101.mika.ui.theme.LocalMikaColors provides colors,
        LocalPlainList provides true,
        content = content,
    )
}

/**
 * 交上这一行的图标,返回「所在组让不让画图标」。组里的取舍([CardNotes.hideIcons])要等各行都交上来,
 * 返回的函数只在测量、绘制时调用;在组合里调用会先画出来、下一帧再整组收起。
 */
@Composable
internal fun rememberCardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector?): () -> Boolean {
    val sink = LocalCardNotes.current ?: return AlwaysShowIcon
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.icons.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.icons[key] = icon }
    return remember(sink) { { !sink.hideIcons } }
}

internal val AlwaysShowIcon: () -> Boolean = { true }
