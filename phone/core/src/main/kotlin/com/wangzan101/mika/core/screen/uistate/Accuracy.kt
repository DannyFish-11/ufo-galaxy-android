package com.wangzan101.mika.core.screen.uistate

import kotlin.math.hypot

/**
 * 用来在新界面里认出「同一个元素」的特征。[context] 是遍历顺序里它前面最近一个有名字的元素,
 * 防止滚动后别处的同名按钮顶上来被误认。[hint]:名字是输入框的提示语/预置词(会轮换);
 * [inList]:元素在列表容器里(列表项会复用,同一位置可能换成别的条目)。
 */
data class ElementLocator(
    val role: String,
    val name: String,
    val resourceId: String?,
    val centerX: Int,
    val centerY: Int,
    val context: String?,
    val hint: Boolean = false,
    val inList: Boolean = false,
)

sealed interface Relocation {
    /** [index] 是新列表里的下标。 */
    data class Found(val index: Int) : Relocation
    /** 还在,但上下文变了或挪得太远。 */
    data object Moved : Relocation
    /** 没名字也没资源 ID,或有好几个一样的。 */
    data object Ambiguous : Relocation
    /** 新界面里没有了。 */
    data object Gone : Relocation
}

/** 找回时允许的最大中心偏移:屏幕短边的这个比例。 */
const val RELOCATE_MAX_SHIFT = 0.15

/** 「还在原地」的偏移上限:屏幕短边的这个比例。 */
const val SAME_SPOT_SHIFT = 0.02

/**
 * 编号过期后在 [after] 里找 [previous] 的唯一对应者。同时满足才算找到:类型、名字、资源 ID 相同,
 * 且在旧列表 [before] 和新列表里都只有这一个;上下文相同;中心挪动不超过短边的 [RELOCATE_MAX_SHIFT]。
 *
 * 页面整体没动(见 [stationary])时再放宽两点,应对轮播、倒计时这类只有局部在变的页面:
 * - 上下文变了但元素还在原地,且不在列表容器里(列表项会复用),照样算找到;
 * - 名字变了,但新旧都有同一个资源 ID、类型相同、还在原地且原地只有它,并且名字只差数字和空白
 *   (「跳过 3」→「跳过 2」),或旧名字是输入框轮换的预置词(hint),也算找到。
 *   「关注」→「已关注」、「下一步」→「确认支付」这类换了含义的不算。
 */
fun relocate(previous: ElementLocator, before: List<ElementLocator>, after: List<ElementLocator>, shortSide: Int): Relocation {
    if (previous.name.isBlank() && previous.resourceId.isNullOrBlank()) return Relocation.Ambiguous
    val spot = shortSide * SAME_SPOT_SHIFT
    val still by lazy { stationary(before, after, spot) }
    fun same(e: ElementLocator) = e.role == previous.role && e.name == previous.name && e.resourceId == previous.resourceId
    val candidates = after.withIndex().filter { same(it.value) }
    if (candidates.isEmpty()) {
        if (previous.resourceId.isNullOrBlank() || !still) return Relocation.Gone
        val inPlace = after.withIndex().filter { (_, e) ->
            e.role == previous.role && e.resourceId == previous.resourceId && shift(e, previous) <= spot
        }
        val found = inPlace.singleOrNull() ?: return Relocation.Gone
        val renamedAlike = previous.hint || stripDigits(found.value.name) == stripDigits(previous.name)
        return if (renamedAlike) Relocation.Found(found.index) else Relocation.Gone
    }
    if (candidates.size > 1 || before.count(::same) > 1) return Relocation.Ambiguous
    val (index, found) = candidates.single()
    val moved = shift(found, previous)
    if (moved > shortSide * RELOCATE_MAX_SHIFT) return Relocation.Moved
    if (found.context != previous.context && !(still && moved <= spot && !previous.inList)) return Relocation.Moved
    return Relocation.Found(index)
}

/**
 * 同一个控件(系统认得是同一个节点)只是挪了一小段:没有名字也没有资源 ID 的控件 [relocate] 认不出来
 * (图标按钮、原版数字滚轮),页面打开的动画、内容被顶上去一点就会过期。其余特征都没变、不在列表里
 * (列表项会复用)、挪动不超过 [RELOCATE_MAX_SHIFT] 时还是它。有名字的照旧走 [relocate],那里还核对上下文。
 */
fun nudged(previous: ElementLocator, now: ElementLocator, shortSide: Int): Boolean =
    previous.name.isBlank() && previous.resourceId.isNullOrBlank() && !previous.inList && !now.inList &&
        now.copy(centerX = previous.centerX, centerY = previous.centerY, context = null) == previous.copy(context = null) &&
        shift(previous, now) <= shortSide * RELOCATE_MAX_SHIFT

private fun stripDigits(s: String) = s.filterNot { it.isDigit() || it.isWhitespace() }

private fun shift(a: ElementLocator, b: ElementLocator) =
    hypot((a.centerX - b.centerX).toDouble(), (a.centerY - b.centerY).toDouble())

/**
 * 页面整体没动:前后都唯一出现的有名元素至少 2 个(开屏页这类页面元素很少),其中八成以上还在原地。
 * 列表滚动、换页时大部分元素都挪了或没了,不满足。
 */
internal fun stationary(before: List<ElementLocator>, after: List<ElementLocator>, spot: Double): Boolean {
    fun key(e: ElementLocator) = Triple(e.role, e.name, e.resourceId)
    val afterByKey = after.filter { it.name.isNotBlank() }.groupBy(::key)
    var shared = 0
    var inPlace = 0
    for ((k, list) in before.filter { it.name.isNotBlank() }.groupBy(::key)) {
        val a = afterByKey[k]?.singleOrNull() ?: continue
        if (list.size != 1) continue
        shared++
        if (shift(list[0], a) <= spot) inPlace++
    }
    return shared >= 2 && inPlace >= shared * 0.8
}

/** 输入框读写。[read] 返回用户可见的实际文字(显示提示语时为空串),读不出(密码框、节点已不在)为 null。 */
interface TextField {
    fun read(): String?
    fun write(text: String): Boolean
    /** 第一次写入后读回不一致时的换通道重试;没有另一通道的字段默认照原方式再写。 */
    fun retry(text: String): Boolean = write(text)
}

/** 比较前去掉所有空白:输入框可能自动给号码分组加空格;全角半角先统一(NFKC),输入法自动转成全角时不算打错。 */
private fun normText(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).filterNot { it.isWhitespace() }

/** 打错了重打之前先清空,最多这么多次,每次读回确认是空的。 */
const val CLEAR_TRIES = 2

/** 尽量清空到读回是空的,最多 [CLEAR_TRIES] 次(有的框会自己带上「¥」,永远清不空)。清的时候读不回了回 false。 */
private suspend fun clearToEmpty(field: TextField, settle: suspend () -> Unit): Boolean {
    repeat(CLEAR_TRIES) {
        if (!field.write("")) return@repeat
        settle()
        val now = field.read() ?: return false
        if (normText(now).isEmpty()) return true
    }
    return true
}

/**
 * 读回是不是「原提示语 + 空白 + 目标文字」这种有歧义的形式。
 * 它可能是控件把标签和正文拼在了一起,也可能用户正文本来就以标签开头;不能删前缀或判成匹配,调用方应停止重试并报 UNKNOWN。
 */
fun ambiguousFieldReadback(shown: String, placeholder: String?, typing: String?): Boolean {
    val label = placeholder?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val wanted = typing?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val value = shown.trim()
    if (!value.startsWith(label) || !value.endsWith(wanted)) return false
    val separatorLength = value.length - label.length - wanted.length
    if (separatorLength <= 0) return false
    return value.substring(label.length, label.length + separatorLength).all { it.isWhitespace() }
}

/**
 * 写入 [text] 并读回核对,不一致重试,最多 [attempts] 次;[settle] 在每次写入后等输入框更新。
 * 只认「写入后读到的文字恰好是目标」;写入前就已经是目标时先清空,清不掉就无法区分写没写进去,返回 UNKNOWN。
 * 空串表示清空,读回为空即 MATCH。
 * 有的输入框对无障碍一直报同一段文字(如提示语),读回永远对不上:每次读回都和写入前一样、
 * 至少有一次写入成功、而 [reacted] 说界面在输入后出现了含所输文字的新文字(联想词等)时,
 * App 其实收到了输入,返回 UNKNOWN 而不是 MISMATCH。
 * [secret](密码框)只写一次、不重试、不读回:密码框读不回原文,重试只会把同一段字又往框里写一遍。
 */
suspend fun typeAndVerify(
    field: TextField,
    text: String,
    attempts: Int = 2,
    settle: suspend () -> Unit = {},
    reacted: () -> Boolean = { false },
    secret: Boolean = false,
): Verification {
    if (secret) {
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    val want = normText(text)
    var baseline = field.read() ?: run {
        // 读不出也照常写一次,但无法核对;写入本身被拒绝不能说成未知
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    if (want.isNotEmpty() && normText(baseline) == want) {
        val cleared = field.write("")
        settle()
        baseline = field.read() ?: return if (cleared) Verification.UNKNOWN else Verification.MISMATCH
        if (normText(baseline) == want) {
            return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
        }
    }
    var stuck = true
    var wrote = false
    var garbled = false
    repeat(attempts) { attempt ->
        // 上一次写进去了但字不对(框里还有别的字):先清空再重打。清不空也照旧重打,不能把已经打好的字清掉就走
        if (attempt > 0 && garbled && !clearToEmpty(field, settle)) return Verification.UNKNOWN
        val accepted = if (attempt == 0) field.write(text) else field.retry(text)
        if (!accepted) return@repeat
        wrote = true
        settle()
        val actual = field.read() ?: return Verification.UNKNOWN
        if (normText(actual) == want) return Verification.MATCH
        garbled = actual != baseline
        if (garbled) stuck = false
    }
    return if (wrote && stuck && reacted()) Verification.UNKNOWN else Verification.MISMATCH
}
