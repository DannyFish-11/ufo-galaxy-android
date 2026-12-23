package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.VideoBackends
import com.wangzan101.mika.core.search.WebSearchProvider
import com.wangzan101.mika.voice.model.VoiceVendor
import com.wangzan101.mika.voice.model.VoiceVendors

/** 一家服务商能拿来做的事。看图是模型的本事(同一家有的模型能看、有的不能),不在这里。 */
enum class Ability { Chat, Image, Video, Listen, Speak, Realtime, Search }

/**
 * 这家出图走哪种接口、先给哪几个模型(照官方文档写)。[presets] 不为 null 时只有这几个聊天预设的地址能出图
 * (比如套餐地址只能聊天)。
 */
data class ImageLine(val protocol: ImageProtocol, val models: List<String>, val presets: List<String>? = null)

/**
 * 一家服务商:名字、能做什么、每样怎么接。界面的「服务商」只认这张表:一家一行,写清这把 Key 能用来做什么;
 * 各用途(出图、视频、听、说、实时、搜索)只列表里写明能做这件事的服务商,不再按接口类型猜。
 *
 * 数据不搬家:聊天服务商仍存在 [ProviderStore],语音账号在语音目录,搜索密钥在搜索设置;这里只把它们认成同一家。
 * - [presets]:这家的聊天预设(ProviderPresets 的 label);已添加的服务商按地址认出预设,再认出是哪一家。
 * - [voice]:这家的语音账号([VoiceVendors] 的 id)。语音账号和聊天是不是同一把 Key 看 [VoiceVendor.chatAccounts]。
 * - [image]、[video]:出图、视频的接口;视频是 [VideoBackends] 的 id。
 * - [search]:网页搜索服务。
 * - [separate]:要另开账号、单独填一次的那几样(比如火山的语音要 App ID 和 Token)。
 * - [keyUrl]:申请 Key 的页面。
 */
data class Vendor(
    val id: String,
    val name: String,
    val presets: List<String> = emptyList(),
    val voice: String? = null,
    val image: ImageLine? = null,
    val video: List<String> = emptyList(),
    val search: WebSearchProvider? = null,
    val separate: Set<Ability> = emptySet(),
    val keyUrl: String? = null,
) {
    val voiceVendor: VoiceVendor? get() = voice?.let(VoiceVendors::byId)

    /** 这个已添加的服务商能不能照 [image] 出图:套餐地址等不在 [ImageLine.presets] 里的不行。 */
    fun imageFor(p: Provider): ImageLine? = image?.takeIf { line ->
        line.presets == null || ProviderPresets.forBaseUrl(p.baseUrl)?.label in line.presets
    }

    /** 这家能做的事,按 [Ability] 的顺序。语音按语音账号里内置的模型算(有听的才算能听)。 */
    val abilities: List<Ability> by lazy {
        val v = voiceVendor?.preview.orEmpty()
        buildList {
            if (presets.isNotEmpty()) add(Ability.Chat)
            if (image != null) add(Ability.Image)
            if (video.isNotEmpty()) add(Ability.Video)
            if (v.any { it.stt != null }) add(Ability.Listen)
            if (v.any { it.tts != null }) add(Ability.Speak)
            if (v.any { it.realtime != null }) add(Ability.Realtime)
            if (search != null) add(Ability.Search)
        }
    }

    fun can(a: Ability) = a in abilities

    /** 这一样和聊天用的是同一把 Key(加了聊天服务商就能用,不用再填)。没有聊天的一家,各样都算单独接。 */
    fun sharesKey(a: Ability): Boolean = presets.isNotEmpty() && a !in separate && when (a) {
        Ability.Listen, Ability.Speak, Ability.Realtime -> voiceVendor?.chatAccounts?.isNotEmpty() == true
        else -> true
    }
}

object Vendors {
    private const val ARK_SEEDANCE = "ark-seedance"
    private const val OPENAI_VIDEOS = "openai-videos"
    private const val DASHSCOPE_WAN = "dashscope-wan"
    private const val MINIMAX_HAILUO = "minimax-hailuo"
    private const val ZHIPU_COGVIDEO = "zhipu-cogvideo"
    private const val SILICONFLOW_VIDEO = "siliconflow-video"
    private const val KLING = "kling"

    val all: List<Vendor> = listOf(
        Vendor("deepseek", "DeepSeek", presets = listOf("DeepSeek"), search = WebSearchProvider.DeepSeek,
            keyUrl = "https://platform.deepseek.com/api_keys"),
        Vendor("bailian", "通义千问 · 阿里云百炼", presets = listOf("通义千问", "阿里云百炼 Token Plan"), voice = "bailian",
            image = ImageLine(ImageProtocol.DashScope, listOf("wan2.7-image", "wan2.7-image-pro", "qwen-image-2.0", "qwen-image-2.0-pro"), listOf("通义千问")),
            video = listOf(DASHSCOPE_WAN),
            keyUrl = "https://bailian.console.aliyun.com/?tab=model#/api-key"),
        Vendor("ark", "火山方舟", presets = listOf("火山方舟", "火山方舟 Coding Plan", "火山方舟 Agent Plan"), voice = "volc",
            image = ImageLine(ImageProtocol.Seedream, listOf("doubao-seedream-5-5-261028"), listOf("火山方舟")),
            video = listOf(ARK_SEEDANCE), separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime),
            keyUrl = "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"),
        Vendor("zhipu", "智谱", presets = listOf("智谱", "智谱 Coding Plan"), voice = "zhipu",
            image = ImageLine(ImageProtocol.Zhipu, listOf("glm-image", "cogview-4-250304", "cogview-3-flash"), listOf("智谱")),
            video = listOf(ZHIPU_COGVIDEO),
            keyUrl = "https://open.bigmodel.cn/usercenter/proj-mgmt/apikeys"),
        Vendor("kimi", "Kimi", presets = listOf("Kimi"), keyUrl = "https://platform.moonshot.cn/console/api-keys"),
        Vendor("siliconflow", "硅基流动", presets = listOf("硅基流动"), voice = "siliconflow",
            image = ImageLine(ImageProtocol.SiliconFlow, listOf("Qwen/Qwen-Image", "Kwai-Kolors/Kolors", "Qwen/Qwen-Image-Edit-2509")),
            video = listOf(SILICONFLOW_VIDEO),
            keyUrl = "https://cloud.siliconflow.cn/account/ak"),
        Vendor("minimax", "MiniMax", presets = listOf("MiniMax"), voice = "minimax",
            image = ImageLine(ImageProtocol.MiniMax, listOf("image-01")), video = listOf(MINIMAX_HAILUO),
            keyUrl = "https://platform.minimaxi.com/user-center/basic-information/interface-key"),
        Vendor("stepfun", "阶跃星辰", presets = listOf("阶跃星辰"), keyUrl = "https://platform.stepfun.com/interface-key"),
        Vendor("hunyuan", "腾讯混元 · 腾讯云", presets = listOf("腾讯混元"), voice = "tencent",
            separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)),
        Vendor("qianfan", "百度千帆", presets = listOf("百度千帆"), keyUrl = "https://console.bce.baidu.com/iam/#/iam/apikey/list"),
        Vendor("openai", "OpenAI", presets = listOf("OpenAI"), voice = "openai",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("gpt-image-1", "gpt-image-1-mini")),
            video = listOf(OPENAI_VIDEOS), keyUrl = "https://platform.openai.com/api-keys"),
        Vendor("gemini", "Google Gemini", presets = listOf("Gemini"), voice = "gemini",
            image = ImageLine(ImageProtocol.GeminiImage, listOf("gemini-2.5-flash-image")),
            search = WebSearchProvider.Google, keyUrl = "https://aistudio.google.com/apikey"),
        Vendor("anthropic", "Anthropic", presets = listOf("Anthropic"), keyUrl = "https://console.anthropic.com/settings/keys"),
        Vendor("xai", "xAI", presets = listOf("xAI"), image = ImageLine(ImageProtocol.Xai, listOf("grok-imagine-image-2.0")), keyUrl = "https://console.x.ai"),
        Vendor("mistral", "Mistral", presets = listOf("Mistral"), keyUrl = "https://console.mistral.ai/api-keys"),
        Vendor("groq", "Groq", presets = listOf("Groq"), voice = "groq", keyUrl = "https://console.groq.com/keys"),
        Vendor("openrouter", "OpenRouter", presets = listOf("OpenRouter"), keyUrl = "https://openrouter.ai/settings/keys"),
        Vendor("opencode", "OpenCode Go", presets = listOf("OpenCode Go")),
        Vendor("cloudflare", "Cloudflare Workers AI", presets = listOf("Cloudflare Workers AI")),
        Vendor("mimo", VoiceVendors.byId("mimo")?.name ?: "MiMo", voice = "mimo"),
        Vendor("xfyun", VoiceVendors.byId("xfyun")?.name ?: "xfyun", voice = "xfyun"),
        Vendor("azure", VoiceVendors.byId("azure")?.name ?: "Azure", voice = "azure"),
        Vendor("elevenlabs", "ElevenLabs", voice = "elevenlabs"),
        Vendor("deepgram", "Deepgram", voice = "deepgram"),
        Vendor("kling", "可灵", video = listOf(KLING), keyUrl = "https://app.klingai.com/global/dev/api-key"),
        Vendor("you", "You.com", search = WebSearchProvider.You, keyUrl = "https://you.com/platform"),
        Vendor("exa", "Exa", search = WebSearchProvider.Exa, keyUrl = "https://dashboard.exa.ai/api-keys"),
        Vendor("jina", "Jina", search = WebSearchProvider.Jina, keyUrl = "https://jina.ai/api-dashboard"),
        Vendor("ollama-cloud", "Ollama 网页搜索", search = WebSearchProvider.Ollama, keyUrl = "https://ollama.com/settings/keys"),
    )

    fun byId(id: String?): Vendor? = all.firstOrNull { it.id == id }

    fun byPreset(label: String?): Vendor? = label?.let { l -> all.firstOrNull { l in it.presets } }

    fun byVoice(voiceVendorId: String?): Vendor? = all.firstOrNull { it.voice != null && it.voice == voiceVendorId }

    fun bySearch(p: WebSearchProvider?): Vendor? = all.firstOrNull { it.search != null && it.search == p }

    /** 已添加的聊天服务商是哪一家:按地址认出预设。自定义地址(中转、自建)认不出,为 null。 */
    fun of(provider: Provider): Vendor? = byPreset(ProviderPresets.forBaseUrl(provider.baseUrl)?.label)

    /** 能做 [a] 的服务商。 */
    fun offering(a: Ability): List<Vendor> = all.filter { it.can(a) }
}
