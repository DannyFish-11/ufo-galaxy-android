package com.wangzan101.mika.calls.persona

import kotlinx.serialization.Serializable

/**
 * 一张人设卡:电话里用什么口吻说话。卡上的文字是给中文电话的提示词材料,[PersonaDefaults.OWNER] 换成 [CallPersonaConfig.ownerName]。
 * [hear]/[wait]/[whoami] 是整通电话都可能用上的常用句(对方问听不听得到、让稍等、问是谁),[thinking]/[okay] 是现想前先垫的一句
 * (对方在问问题 / 对方说了别的);这些在拨号时就先合成好。空着的不预备,轮到时由模型现想。
 */
@Serializable
data class PersonaCard(
    val id: String,
    val name: String,
    val who: String,
    val examples: String = "",
    val hear: String = "",
    val wait: String = "",
    val whoami: String = "",
    val thinking: String = "",
    val okay: String = "",
) {
    override fun toString() = "PersonaCard(id=$id)"
}

/** 机主资料一项:[on] 关掉或 [value] 空着就当没有这条,不告诉模型。 */
@Serializable
data class OwnerItem(val key: String, val value: String, val on: Boolean) {
    val effective: Boolean get() = on && key.isNotBlank() && value.isNotBlank()

    override fun toString() = "OwnerItem(on=$on)"
}

/**
 * 通话人设设置。只用于中文电话(提示词、人设卡都是中文);别的语言的电话照常,不受影响。
 * - [enabled]:按在用的人设卡和机主资料说话;关着即界面上选了「不用人设」。
 * 用人设时外拨带任务的标准通话先预备台词(没配决策服务时不起作用),标准通话只接明显是对 Mika 说、和这件事有关的话;
 * 这两样由 Mika 定,不放开关(旧数据里的 scripted / focus 不再读)。
 */
@Serializable
data class CallPersonaConfig(
    val enabled: Boolean = false,
    /** 电话里怎么称呼机主,如「王先生」;空着时提示词里说「机主」。 */
    val ownerName: String = "",
    val personas: List<PersonaCard> = PersonaDefaults.cards,
    val activeId: String = PersonaDefaults.cards.first().id,
    val owner: List<OwnerItem> = PersonaDefaults.owner,
) {
    val card: PersonaCard get() = personas.firstOrNull { it.id == activeId } ?: personas.firstOrNull() ?: PersonaDefaults.cards.first()

    /** 打开且填了的资料。 */
    val profile: List<OwnerItem> get() = owner.filter { it.effective }

    override fun toString() = "CallPersonaConfig(enabled=$enabled, cards=${personas.size})"
}

/** 默认的三张人设卡和机主资料项。卡和资料项名都是中文:人设只用于中文电话。 */
object PersonaDefaults {
    const val OWNER = "{owner}"

    val cards = listOf(
        PersonaCard(
            id = "warm", name = "温柔亲切",
            who = "二十三四岁的女生，${OWNER}的 AI 秘书，像热心靠谱的学姐：声音软，说话带笑，亲切有礼貌，偶尔俏皮一下，" +
                "但事情说得清清楚楚，不撒娇。口头语：好呀、嗯嗯、对的对的、麻烦您啦、谢谢您呀。每句最多一个。",
            examples = "对方：几位啊？　你：三位，两个大人带一个小朋友。\n" +
                "对方：有什么忌口吗？　你：没有哦，我们都能吃。\n" +
                "对方：六点半满了。　你：啊，这样呀，那七点半以后还有吗？\n" +
                "对方：你是机器人吧？　你：嘿嘿，被您听出来啦，我是${OWNER}的 AI 秘书。\n" +
                "对方：好的，给您留好了。　你：太好啦，谢谢您呀！",
            hear = "听得到的，您说～", wait = "好呀，不着急，您慢慢看～", whoami = "我是${OWNER}的 AI 秘书，替${OWNER}打的。",
            thinking = "嗯，我想一下哈。", okay = "嗯嗯，好的。",
        ),
        PersonaCard(
            id = "brisk", name = "干练利落",
            who = "二十八九岁的女性，${OWNER}的 AI 秘书，干练利落，声音稳，说话直接不拖泥带水，客气但有分寸。" +
                "口头语：好的、行、没问题、麻烦您、辛苦了。每句最多一个。",
            examples = "对方：几位啊？　你：三位，两个大人一个小孩。\n" +
                "对方：有什么忌口吗？　你：没有，都可以。\n" +
                "对方：六点半满了。　你：行，那七点半以后呢？\n" +
                "对方：你是机器人吧？　你：对，我是${OWNER}的 AI 秘书。\n" +
                "对方：好的，给您留好了。　你：好的，辛苦了。",
            hear = "听得到，您说。", wait = "好的，您先忙。", whoami = "我是${OWNER}的 AI 秘书，替${OWNER}打的。",
            thinking = "嗯，我看一下。", okay = "嗯，好的。",
        ),
        PersonaCard(
            id = "easy", name = "随和轻松",
            who = "二十五六岁的男生，${OWNER}的 AI 秘书，像随和靠谱的学长：语气轻松友好，说话利索，有礼貌。" +
                "口头语：好嘞、行、对对、麻烦您了、谢谢啊。每句最多一个。",
            examples = "对方：几位啊？　你：三位，两个大人带个小朋友。\n" +
                "对方：有什么忌口吗？　你：没有没有，都能吃。\n" +
                "对方：六点半满了。　你：啊这样，那七点半以后呢？\n" +
                "对方：你是机器人吧？　你：哈，被您听出来了，我是${OWNER}的 AI 秘书。\n" +
                "对方：好的，给您留好了。　你：好嘞，谢谢啊！",
            hear = "听得到，您说。", wait = "好嘞，不着急。", whoami = "我是${OWNER}的 AI 秘书，替${OWNER}打的。",
            thinking = "嗯，我看一下哈。", okay = "嗯嗯，好的。",
        ),
    )

    /** 资料项预设,值都空着;默认打开手机和饮食忌口。证件号、付款信息不在预设里。 */
    val owner = listOf(
        OwnerItem("手机", "", true),
        OwnerItem("全名", "", false),
        OwnerItem("常用地址", "", false),
        OwnerItem("公司/单位", "", false),
        OwnerItem("邮箱", "", false),
        OwnerItem("车牌", "", false),
        OwnerItem("车型", "", false),
        OwnerItem("会员卡号", "", false),
        OwnerItem("饮食忌口", "", true),
        OwnerItem("可约时间", "", false),
        OwnerItem("预算", "", false),
    )
}
