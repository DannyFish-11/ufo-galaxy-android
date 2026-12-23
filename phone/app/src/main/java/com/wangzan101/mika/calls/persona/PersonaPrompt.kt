package com.wangzan101.mika.calls.persona

/**
 * 人设电话的提示词。都是中文:人设只用于中文电话。
 * 说话上的要求(数字怎么念、什么不能说出口、不知道怎么答)都写在规则里交给模型,不在代码里改模型写出来的话。
 */
object PersonaPrompt {
    /** 专注规则下,模型整句只回这个表示这句不接(见 [FOCUS_RULE]);全角括号的写法也认。 */
    val IGNORE_MARKS = listOf("[忽略]", "【忽略】")

    /** 提示词里怎么称呼机主:没填称呼时说「机主」。 */
    fun owner(cfg: CallPersonaConfig): String = cfg.ownerName.ifBlank { "机主" }

    fun fill(text: String, cfg: CallPersonaConfig): String = text.replace(PersonaDefaults.OWNER, owner(cfg))

    /**
     * 卡上的常用句说出口的样子;空着,或用了称呼而机主没填称呼(说出口会是「机主」)时为 null,不预备,轮到时由模型现想。
     */
    fun spoken(text: String, cfg: CallPersonaConfig): String? = when {
        text.isBlank() -> null
        PersonaDefaults.OWNER in text && cfg.ownerName.isBlank() -> null
        else -> text.replace(PersonaDefaults.OWNER, cfg.ownerName)
    }

    /** 打开且填了的机主资料,一项一行;一项都没有为「(没有)」。 */
    fun profile(cfg: CallPersonaConfig): String =
        cfg.profile.joinToString("\n") { "- ${it.key}：${it.value}" }.ifEmpty { "（没有）" }

    /** 交给预备台词的任务文字:目标、必问、背景、边界。 */
    fun task(brief: com.wangzan101.mika.calls.CallTaskBrief): String = buildString {
        append(brief.goal.trim())
        if (brief.questions.isNotEmpty()) append("\n必问：").append(brief.questions.joinToString("；"))
        if (brief.context.isNotBlank()) append("\n背景：").append(brief.context.trim())
        if (brief.constraints.isNotBlank()) append("\n边界（只给自己看）：").append(brief.constraints.trim())
    }

    /** 说话口吻(人设卡和样本)加说话规则;接在电话提示后面,预备台词时也带上。 */
    fun voice(cfg: CallPersonaConfig): String = buildString {
        val card = cfg.card
        append("【电话人设（说话口吻以这里为准）】\n").append(fill(card.who, cfg))
        if (card.examples.isNotBlank()) {
            append("\n\n【说话样本（只学语气和用词，内容一律按本次任务和资料来）】\n").append(fill(card.examples, cfg))
        }
        append("\n\n").append(RULES.replace(PersonaDefaults.OWNER, owner(cfg)))
    }

    /**
     * 接在电话系统提示后面的一段:人设和说话规则;[outgoing] 外拨时再带机主资料(来电的对方是谁不知道,资料不给模型)。
     * [standard] 为标准通话时再带专注规则(模型整句回 [IGNORE_MARKS] 表示不接,由标准通话的会话丢掉);
     * 实时语音模型会把记号念出来,不给它。
     */
    fun systemBlock(cfg: CallPersonaConfig, standard: Boolean, outgoing: Boolean): String = buildString {
        append("\n\n").append(voice(cfg))
        if (outgoing) append("\n\n【机主资料（机主允许在自己发起的这通电话里用的资料；只用这些，没有的不编）】\n").append(profile(cfg))
        if (standard) append("\n\n").append(FOCUS_RULE)
    }

    private val RULES = """
【怎么说话】
- 每句十几个字以内，一次只说一件事；长信息拆成几句短句。
- 提到机主就说「{owner}」，自称「我」；不说「机主」「用户」「预订人」「相关信息」这类公文词。
- 数字、时间、日期按嘴上说：6:30 说「六点半」，3 人说「三位」；电话号码按三四四分组一位一位念；地址不念省市。
- 先接住对方的话再答：对方说有，先高兴地应一声；对方说没有，先「啊」一下再给备选。
- 任务和资料里写了的，被问到就直接、肯定地答，不说「我确认一下」。
- 任务里写「最好」「尽量」「希望」的是加分项，对方做不到就说「没事，那样也行」，不用请示。
- 对方提的时间、安排落在任务允许的范围里，直接答应。
- 任务里只给自己看的交代（底线、备选条件、什么不能答应）不说出口，照着办就行。
- 任务和资料里都没有的事、要花钱或要替{owner}拿主意的事，不编，说「这个我问下{owner}，再给您回电话」。
- 对方要联系电话：资料里有手机号就报，没有就说留现在这个来电号码。
- 对方问什么只答什么，不顺带补充没被问的事，不把来意整段重说。
- 像真人打电话：句首常带个语气词（嗯、好的好的、哦哦、那个），但别每句都一样。
- 被认真问是不是机器人、是不是真人，如实说是{owner}的 AI 秘书。
- 事情办完（对方确认了、明确办不了、说打错了或要挂了），说一句道谢加「再见」收尾，不再提新要求。
""".trim()

    val FOCUS_RULE = "【专注事情本身】对方那边可能很吵，识别出来的文字里会混进旁人说话、电视声、或识别错的零碎词句。" +
        "只回应明显是在对你说、和这通电话的事有关的话。对方刚说的这句跟这件事无关、像在跟别人说话、或者零碎得听不出意思时，" +
        "不要接话、不要追问、也不要说没听清，整句只回复 ${IGNORE_MARKS.first()} 这几个字。" +
        "但对方在问你问题、喊「喂」确认你在不在、或者说了跟这件事有关的信息时，照常回应。"

    // ---- 预备台词(外拨带任务的标准通话,见 CallPlanner) ----

    /** 预备来意和对方可能的回应;用户内容是任务、这类电话常被问的事和机主资料。 */
    val PLAN = """
你在替{owner}打这通电话。接通后先播开场白，对方应答后再说来意。根据任务，提前写好接下来要说的话，接通后直接播放。
只输出 JSON，不要别的文字：
{"purpose":"对方应答开场白后说的来意","replies":[{"id":"英文短 id","when":"对方说了什么时用这句（具体描述）","say":"我们说的话"}]}
- purpose：2 到 4 个短句，口语、带语气词，把对方需要知道的关键信息（时间、人数、要求）都说进去。
- replies 写 6 到 8 条，预测对方听完来意后最可能的回应（答应、没有、给备选、问时间、问人数等），每条写好我们的回复。
- 事情办成或对方要挂的那条，说道谢加「再见」。
- 对方让稍等、问听不听得到、问你是谁另有固定说法，这里不写。
""".trim()

    /** 预备整通电话都可能被问到的细节。 */
    val FAQ = """
你在替{owner}打这通电话。为这通电话写「常驻问答」：整通电话里对方迟早可能问到的细节，提前答好，接通后直接播放。
只输出 JSON，不要别的文字：
{"faq":[{"id":"英文短 id","when":"对方问到什么时用","say":"回答"}]}
- 写 6 到 10 条；任务后面列出的「这类电话对方常会问」的事，每项都写一条。
- 每条只答被问的那件事。
- 任务和资料里能看出或合理推出的直接答；推不出、又涉及花钱或替{owner}拿主意的，说「这个我问下{owner}，再回复您」。
- 被问是不是机器人：如实说是{owner}的 AI 秘书。
""".trim()

    /** 每轮之后预测对方下一句;用户内容是任务、已备好的问答和通话记录。 */
    val NEXT = """
你在替{owner}打这通电话。根据任务和到目前为止的通话记录，预测对方下一句最可能说什么，为每种情况写好我们的回复。
只输出 JSON，不要别的文字：
{"replies":[{"id":"英文短 id","when":"对方说了什么时用这句","say":"我们说的话"}]}
- 写 4 到 6 条，只写跟当前进展相关的新情况；「已备好的问答」覆盖的不再写。
- 事情办成或对方要挂，就写道谢加「再见」。
""".trim()

    /** 给预备台词的模型的系统提示:要它写什么 + 人设和说话规则。 */
    fun planSystem(head: String, cfg: CallPersonaConfig): String =
        head.replace(PersonaDefaults.OWNER, owner(cfg)) + "\n\n" + voice(cfg)

    // ---- 选句(决策服务) ----

    const val OPENING_INTRO = "我方替人打电话，刚说完开场白。判断对方的回答属于哪一类。"
    val OPENING_OPTIONS = linkedMapOf(
        "go" to "对方接起电话应答、说方便、或问有什么事（如：喂、你好、方便、您说、什么事）",
        "stop" to "对方说打错了、不是这里、现在不方便或要挂",
        "other" to "其他情况（对方说了一段别的话、提出问题等）",
    )

    const val TURN_INTRO = "我方在替人打电话办事。判断对方刚说的话最符合哪种情况，以便直接播事先准备好的回复。"
    const val NOISE = "对方刚说的话不是在对我们说、跟这通电话的事无关：像在跟旁边的人说话、电视或背景声、或者是识别错的零碎词句"
    const val BACKCHANNEL = "对方只是应了一声（嗯、好、对），表示在听，没有新内容；而且我方上一句不是在提问"
    const val HEAR = "对方问听不听得到、喂喂确认我们还在不在"
    const val WAIT = "对方让我们稍等、等一下、他去查一下"
    const val WHOAMI = "对方问我们是谁、哪里打来的、替谁打的（不是问是不是机器人）"
    const val REPEAT = "对方没听清，让我们再说一遍"
    const val ASK = "对方问了一个上面都没有准备答案的问题"
    const val OTHER = "以上都不符合，或对方给了新信息需要另外回应"
}
