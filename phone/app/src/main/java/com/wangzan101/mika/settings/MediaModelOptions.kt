package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ListedModel

/** 图片或视频模型选择页区分的媒体类型。 */
enum class MediaKind { Image, Video }

/**
 * 一家服务商在图片 / 视频页的候选模型：
 * - [primary]：直接展示的可点选模型（内置预设 + 目录里匹配该能力的模型 + 当前已选模型）；
 * - [others]：服务商目录里其余未明确排除的模型，可通过搜索框或「查看全部」展开点选，不把有效但命名特殊的模型误藏。
 */
data class MediaModelCandidates(
    val primary: List<String>,
    val others: List<String>,
) {
    val allCount: Int get() = primary.size + others.size
    val isEmpty: Boolean get() = primary.isEmpty() && others.isEmpty()
}

/** 结合搜索词与展开状态后，页面实际渲染的模型片段。 */
data class MediaVisibleModels(
    val shown: List<String>,
    val hiddenCount: Int,
    val canShowAll: Boolean,
)

/**
 * 从内置预设与服务商模型目录里整理图片 / 视频候选模型；纯函数，不碰存储或界面。
 * 规则与对话模型选择（[ModelOptions]）保持一致：优先信接口明确给出的能力字段，其次按模型名分词匹配，
 * 排除明显无关的向量/重排/语音/审核及另一媒体类型，但把未明确排除的其余目录模型保留在 [MediaModelCandidates.others]，
 * 保证自定义命名模型或接入点 ID 仍能搜到、展开并直接点选。
 */
object MediaModelOptions {
    const val FILTER_FROM = 8
    const val MAX_VISIBLE = 80

    /** 候选总数超过门槛或当前已有筛选内容时显示搜索框，避免候选数回落后残留筛选无法清除。 */
    fun showFilter(totalSearchable: Int, filter: String): Boolean =
        totalSearchable > FILTER_FROM || filter.isNotEmpty()

    private val TOKEN_SPLIT = Regex("[^a-z0-9]+")

    private val NON_MEDIA_PREFIXES = listOf(
        "embed", "rerank", "tts", "whisper", "transcribe", "speech", "audio", "realtime", "moderation", "ocr", "asr",
    )

    private val IMAGE_EXACT = setOf(
        "image", "images", "imagen", "dall", "flux", "kolors", "cogview", "seedream", "wanx",
        "t2i", "i2i", "sdxl", "sd3", "diffusion", "midjourney", "ideogram", "recraft",
        "kandinsky", "hidream", "jimeng", "irag", "banana",
    )
    private val IMAGE_PREFIXES = listOf("cogview", "seedream", "imagen", "kolors", "dall")

    private val VIDEO_EXACT = setOf(
        "video", "videos", "t2v", "i2v", "v2v", "sora", "veo", "seedance", "hailuo",
        "kling", "ltx", "vidu", "pixverse", "pika", "runway", "skyreels", "mochi",
    )
    private val VIDEO_PREFIXES = listOf("cogvideo", "video")

    private fun tokensOf(id: String): List<String> =
        id.lowercase().split(TOKEN_SPLIT).filter { it.isNotEmpty() }

    private fun looksNonMedia(tokens: List<String>): Boolean =
        tokens.any { part -> NON_MEDIA_PREFIXES.any { part.startsWith(it) } }

    private fun looksImageByName(tokens: List<String>): Boolean =
        tokens.any { it in IMAGE_EXACT || IMAGE_PREFIXES.any { prefix -> it.startsWith(prefix) } }

    private fun looksVideoByName(tokens: List<String>): Boolean =
        tokens.any { it in VIDEO_EXACT || VIDEO_PREFIXES.any { prefix -> it.startsWith(prefix) } }

    /** 模型是否明确或从命名看属于图片生成模型。 */
    fun isImageCandidate(model: ListedModel): Boolean {
        if (model.imageOutput == true) return true
        if (model.videoOutput == true) return false
        val tokens = tokensOf(model.id)
        if (looksNonMedia(tokens) || looksVideoByName(tokens)) return false
        return looksImageByName(tokens)
    }

    /** 模型是否明确或从命名看属于视频生成模型。 */
    fun isVideoCandidate(model: ListedModel): Boolean {
        if (model.videoOutput == true) return true
        if (model.imageOutput == true) return false
        val tokens = tokensOf(model.id)
        if (looksNonMedia(tokens)) return false
        if (looksVideoByName(tokens)) return true
        return false
    }

    /** 明显不属于 [kind] 的模型（向量/语音/审核/另一媒体类型，或接口标为非对话且无匹配媒体信号）。 */
    fun isExcluded(kind: MediaKind, model: ListedModel): Boolean {
        if (kind == MediaKind.Image && model.imageOutput == true) return false
        if (kind == MediaKind.Video && model.videoOutput == true) return false
        if (kind == MediaKind.Image && model.videoOutput == true) return true
        if (kind == MediaKind.Video && model.imageOutput == true) return true
        val tokens = tokensOf(model.id)
        if (looksNonMedia(tokens)) return true
        val looksImage = looksImageByName(tokens)
        val looksVideo = looksVideoByName(tokens)
        return when (kind) {
            MediaKind.Image -> looksVideo || (model.chat == false && !looksImage)
            MediaKind.Video -> (looksImage && !looksVideo) || (model.chat == false && !looksVideo)
        }
    }

    /**
     * 合并 [recommended] 与服务商列出的 [listed]，保留次序并去重；
     * 若当前已选 [selected] 不在主候选里，会提进 [MediaModelCandidates.primary] 并从 [MediaModelCandidates.others] 移除。
     */
    fun resolve(
        kind: MediaKind,
        recommended: List<String>,
        listed: List<ListedModel>,
        selected: String? = null,
    ): MediaModelCandidates {
        val primary = LinkedHashSet<String>()
        recommended.forEach { raw ->
            val id = raw.trim()
            if (id.isNotEmpty()) primary.add(id)
        }
        listed.forEach { model ->
            val id = model.id.trim()
            if (id.isEmpty() || id in primary) return@forEach
            val matched = if (kind == MediaKind.Image) isImageCandidate(model) else isVideoCandidate(model)
            if (matched) primary.add(id)
        }
        val others = LinkedHashSet<String>()
        listed.forEach { model ->
            val id = model.id.trim()
            if (id.isEmpty() || id in primary || isExcluded(kind, model)) return@forEach
            others.add(id)
        }
        val selectedClean = selected?.trim()?.takeIf { it.isNotEmpty() }
        if (selectedClean != null && selectedClean !in primary) {
            primary.add(selectedClean)
            others.remove(selectedClean)
        }
        return MediaModelCandidates(primary.toList(), others.toList())
    }

    /** 按搜索词、展开状态和条数上限计算实际展示的模型列表；当前已选模型在截断时仍保持可见。 */
    fun visible(
        candidates: MediaModelCandidates,
        query: String,
        showAll: Boolean,
        selected: String? = null,
        maxItems: Int = MAX_VISIBLE,
    ): MediaVisibleModels {
        val q = query.trim()
        val selectedClean = selected?.trim()?.takeIf { it.isNotEmpty() }
        if (q.isNotEmpty()) {
            val matched = (candidates.primary + candidates.others).filter { it.contains(q, ignoreCase = true) }
            val shown = takeKeepingSelected(matched, selectedClean, maxItems)
            return MediaVisibleModels(
                shown = shown,
                hiddenCount = (matched.size - shown.size).coerceAtLeast(0),
                canShowAll = false,
            )
        }
        val pool = if (showAll) candidates.primary + candidates.others else candidates.primary
        val shown = takeKeepingSelected(pool, selectedClean, maxItems)
        return MediaVisibleModels(
            shown = shown,
            hiddenCount = (pool.size - shown.size).coerceAtLeast(0),
            canShowAll = !showAll && candidates.others.isNotEmpty(),
        )
    }

    /** 历史独立图片服务对应的内置推荐模型：匹配官方地址或专用协议方言时给出，未知中转地址留空。 */
    fun presetImageModels(protocol: ImageProtocol, baseUrl: String): List<String> =
        Vendors.byPreset(ProviderPresets.forBaseUrl(baseUrl)?.label)
            ?.image?.takeIf { it.protocol == protocol }?.models
            ?: Vendors.all.firstOrNull { it.image?.protocol == protocol && protocol.dialect != null }?.image?.models
            ?: emptyList()

    private fun takeKeepingSelected(list: List<String>, selected: String?, maxItems: Int): List<String> {
        if (maxItems <= 0) return emptyList()
        if (list.size <= maxItems) return list
        val head = list.take(maxItems)
        if (selected != null && selected !in head && selected in list) {
            return listOf(selected) + head.dropLast(1)
        }
        return head
    }
}
