package com.wangzan101.mika.core.learn.memory

/**
 * 一种语言里「明确肯定」「否定或纠错」「助手在建议或提问」的三组说法。[prepare] 先把要判的话归一(转小写、去阿拉伯语发音符号之类),再匹配。
 * 肯定看整句的开头,否定看整句,建议看助手上一轮的回答。
 */
private class Confirmations(
    /** 这一块的名字(语言代码,印尼语写 id);测试里钉住清单用。 */
    val name: String,
    val prepare: (String) -> String = { it },
    val yes: Regex,
    val no: Regex,
    val proposal: Regex,
)

/**
 * 记忆跨轮引用里「上一轮用户明确肯定了再上一轮助手的建议或提问」在各语言里的说法,给 [UserUtterances.addPreviousConfirmation] 判。
 * 一种语言一块([Confirmations]),只收没歧义的说法;中英文那一块的正则原来就在 [UserUtterances] 里,原样搬来。
 * 不做语言检测:哪种语言的说法命中就算哪种;任一种语言的否定都否决。
 * 新加一种语言就是再加一块,不放心哪块整块删掉即可——删掉只是那种语言又回到「不认」,别的不受影响。
 */
internal object MemoryConfirmations {
    private val AR_DIACRITICS = Regex("[\\u064B-\\u0652\\u0670\\u0640\\u0653-\\u0655]")

    // 中文、英文:好的、行、可以、对、yes、sure、ok … / 不、别、算了、no、not、but … / 建议、要不要、我可以、shall I …
    private val zhEn = Confirmations(
        name = "zh-en",
        yes = Regex("""^(?:(?:嗯+|恩+|呃|哦|噢|啊)[\s,，。.!！~～]*)?(?:好的?|好呀|好嘞|行|可以|对的?|是的?|没错|同意|就这样|就这么|ok(?:ay)?|yes|yeah|yep|sure|correct|exactly|agreed|sounds\s+good|go\s+ahead)(?=$|[\s,，。.!！:：;；~～])""", RegexOption.IGNORE_CASE),
        no = Regex("""不|别|算了|取消|但是|不过|\b(?:no|not|don't|do\s+not|stop|cancel|wrong|but)\b""", RegexOption.IGNORE_CASE),
        proposal = Regex("""建议|推荐|可以叫|叫我|命名为|起名|名字|要不要|不如|我可以|你觉得|怎么样|suggest|recommend|how\s+about|would\s+you\s+like|shall\s+(?:i|we)|you\s+can\s+call|i\s+(?:can|could)|let['’]s""", RegexOption.IGNORE_CASE),
    )

    // 繁體中文:好的、可以、對、沒錯、沒問題 / 別記、不過、還是不要 / 建議、要不要、需不需要、我可以、你覺得
    private val zhHant = Confirmations(
        name = "zh-Hant",
        yes = Regex("""^(?:(?:嗯+|恩+|呃|哦|噢|啊)[\s,，。.!！~～]*)?(?:好(?:的|呀|嘞|哦|喔|啊|啦)?|行|可以(?:呀|喔|啊|的)?|對(?:的|啦|啊)?|是(?:的|啊)?|沒錯|沒問題|同意|就這樣|就這麼|ok(?:ay)?)(?=$|[\s,，。.!！:：;；~～])""", RegexOption.IGNORE_CASE),
        no = Regex("""不|別(?:記|記住|記著|存|保存|這樣|做|急|擔心)|算了|取消|但是|不過|還是不要|還是不用"""),
        proposal = Regex("""建議|推薦|要不要|不如|需不需要|我可以|你覺得|怎麼樣|命名為|起名|可以叫|叫我"""),
    )

    // 日本語:はい、ええ、うん、ぜひ、お願いします、いいですよ / いいえ、違います、ないで、要らない、でも / ですか、ますか、しましょうか、できます
    private val ja = Confirmations(
        name = "ja",
        yes = Regex("""^(?:あ[、\s]*)?(?:はい(?:[、\s]*(?:ぜひ)?(?:お願い|おねがい)(?:します|ね|しますね)?)?|ええ|うん|ぜひ(?:お願い|おねがい)(?:します|ね|しますね)?|ぜひ(?=$|[\s、。，．!！?？])|お願い(?:します|ね)?|おねがい(?:します|ね)?|わかりました|分かりました|了解です|了解しました|かしこまりました|いいですよ|いいですね|いいよ|オーケー|おっけー|オッケー|そうしてください|そうしましょう)(?=$|[\s、。，．!！?？])"""),
        no = Regex("""いいえ|(?:^|[、\s])いえ(?:[、。\s]|$)|いや|ちがいます|違います|ちがう|違う|違います|なくて(?:いい|結構|かまわない|かまいません)|ないで(?:ください|ね|ほしい)|しないで|しなくて|要らない|いらない|不要|結構です|やめて|やめないで|忘れて(?:ください|ほしい|くれ)|でも|けど|けれど|今は"""),
        proposal = Regex("""ですか|ますか|ましょうか|でしょうか|いかがですか|いかがでしょうか|おすすめします|お勧めします|提案します|ご提案します|できます|可能です|ましょう(?:か)?|しませんか|よろしいですか|いいですか"""),
    )

    // 한국어:네、예、좋아요、그래요、부탁드려요、물론이죠 / 아니요、하지 마세요、그만둬요、필요 없어요、하지만 / ~할까요、제가、추천、원하세요
    private val ko = Confirmations(
        name = "ko",
        yes = Regex("""^(?:네|예|응|그래요|그래|좋아요|좋습니다|좋아|알겠어요|알겠습니다|부탁드려요|부탁드립니다|부탁해요|오케이|오케|okay|ok|맞아요|맞습니다|그렇게 해 주세요|그렇게 해요|해 주세요|진행해 주세요|진행하세요|동의해요|동의합니다|당연하죠|물론이죠|물론이에요|물론입니다)(?=$|[\s,，.。!！?？])"""),
        no = Regex("""아니요|아니에요|아니|아닙니다|하지 마세요|하지 마|하지마|하지 말아요|하지 않아요|하지 않겠어요|하지 않기|그만두|그만둬|그만해|그만 하|취소|틀렸|틀린|잘못|필요 없|필요없|안 필요|지워|지우지|잊어버리|잊어 줘|잊어주세요|싫어|됐어요|됐어|말고|안 해요|안해요|안 할래|안 할게|하지만|그런데|근데|그렇지만|아직은|아직 안"""),
        proposal = Regex("""까요|어떨까|좋겠어요|좋을 것 같|추천|제안|제가|저희가|해 드릴게요|드릴게요|하는 게 좋겠|하시겠어요|원하시나요|원하세요|하고 싶으세요|하실래요|해 볼까요|기억해 두면|저장해 두면"""),
    )

    // Русский:да、конечно、давайте、хорошо、согласен / нет、не надо、стой、забудь、но / могу、хотите、предлагаю、стоит ли、как насчёт
    private val ru = Confirmations(
        name = "ru",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:да(?!\s*ну(?![\p{L}]))|конечно|разумеется|безусловно|давай(?:те)?|хорошо|ладно|ок|окей|окэй|согласен|согласна|согласны|точно|верно|всё верно|все верно|именно|годится|подходит|иди|валяй|вперёд|вперед|без проблем)(?=$|[\s,;:!.?…])"""),
        no = Regex("""(?:^|[\s,.;:!?])нет(?![\p{L}])|неа|не надо|не нужно|не стоит|не требуется|отмен|стоп|стой(?:те)?(?![\p{L}])|неверно|неправильно|не так|ошибк|забудь|лучше не|ни в коем случае|(?<!\p{L})но(?!\p{L})|(?<!\p{L})однако(?!\p{L})|да ну|да ладно|пока не|пока нет|ещё не|еще не|не сейчас|вряд ли"""),
        proposal = Regex("""могу|мог бы|может быть|хотите|желаете|предлагаю|предложить|рекомендую|советую|стоит ли|надо ли|как насчёт|как насчет|что если|давайте я|давай я|может,? мне|может,? я|стоит запомнить|стоит сохранить"""),
    )

    // Español:sí、vale、claro、de acuerdo、perfecto / no、pero、mejor no、todavía no、olvídalo / puedo、quieres que、te sugiero、qué te parece
    private val es = Confirmations(
        name = "es",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:sí(?![\p{L}])|si(?=$|[,.;:!?…])|vale|ok(?:ay)?(?![\p{L}])|claro|por supuesto|desde luego|de acuerdo|está bien|esta bien|está perfecto|está perfecta|perfecto|perfecta|adelante|correcto|exacto|afirmativo|me parece bien|me parece perfecto|me parece buena idea|me parece perfect|buena idea|genial|venga)(?=$|[\s,;:!.?…])"""),
        no = Regex("""(?<!\p{L})no(?![\p{L}])|pero|sin embargo|aunque|no lo hagas|no hace falta|no es necesario|cancela|cancelar|anula|anular|detente|espera|mal(?![\p{L}])|incorrect|erróne|errone|equivocad|olvídalo|olvidalo|olvída(?![\p{L}])|olvida(?![\p{L}])|mejor no|todavía no|todavia no|aún no|aun no|ahora no|de momento no|en absoluto"""),
        proposal = Regex("""puedo|podría|podria|quieres que|te gustaría|te gustaria|qué te parece|que te parece|te sugiero|sugiero|recomiendo|te recomiendo|te propongo|propongo|cómo sería|como seria|sería (?:buena idea|bueno|útil|util)|seria (?:buena idea|bueno|util)|conviene|deberíamos|deberiamos|lo hago|lo guardo|lo recuerdo|lo apunto|te lo guardo|te lo apunto"""),
    )

    // Português:sim、claro、com certeza、de acordo、tá bom / não、porém、melhor não、esquece、ainda não / posso、quer que、que tal、o que acha
    private val pt = Confirmations(
        name = "pt",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:sim(?=$|[,.;:!?…])|claro|com certeza|de acordo|sem problema|sem problemas|tá bom|ta bom|está bom|esta bom|está bem|esta bem|tudo certo|correto|exato|exacto|perfeito|pode fazer|pode guardar|pode salvar|pode anotar|tranquilo|ok(?:ay)?(?![\p{L}]))(?=$|[\s,;:!.?…])"""),
        no = Regex("""não|mas (?:mais tarde|ainda não|não|por enquanto|depois|calma)|porém|porem|contudo|todavia|não precisa|não é preciso|não é necessário|cancela|cancelar|anula|anular|pare(?![\p{L}])|espere|espera|errad|incorret|esquece|esqueça|esqueca|melhor não|melhor nao|ainda não|agora não|de jeito nenhum|de forma alguma|jamais"""),
        proposal = Regex("""posso|quer que|gostaria|gostarias|sugiro|recomendo|te sugiro|te recomendo|te proponho|proponho|que tal|o que acha|o que você acha|o que você acharia|seria (?:bom|boa|uma boa|útil|util)|convém|conviém|aconselho|eu faço|eu lembro|eu guardo|eu anoto|vou lembrar|vou guardar|vou anotar"""),
    )

    // Türkçe:evet、tabii、tamam、olur、elbette / hayır、ama、yapma、gerek yok、unut / ~ayım mı、olur mu、ister misin、öneririm
    private val tr = Confirmations(
        name = "tr",
        prepare = { it.lowercase().replace("\u0307", "") },
        yes = Regex("""^(?:evet|tabii(?: ki)?|tabi(?: ki)?|tamam|olur(?!\s*(?:mu|mı)(?![\p{L}]))(?![\p{L}])|elbette|kesinlikle|kesin(?![\p{L}])|doğru|dogru|aynen|peki|haklısın|haklısınız|memnuniyetle)(?=$|[\s,;:!.?…])"""),
        no = Regex("""(?<!\p{L})hayır(?!\p{L})|(?<!\p{L})hayir(?!\p{L})|(?<!\p{L})ama(?!\p{L})|(?<!\p{L})fakat(?!\p{L})|(?<!\p{L})ancak(?!\p{L})|(?<!\p{L})lakin(?!\p{L})|(?<!\p{L})yapma(?!\p{L})|(?<!\p{L})yapmayın(?!\p{L})|(?<!\p{L})yapmayin(?!\p{L})|(?<!\p{L})iptal(?!\p{L})|(?<!\p{L})yanlış(?!\p{L})|(?<!\p{L})yanlis(?!\p{L})|gerek yok|gerekmez|gerekmiyor|unut|olmaz|olmasın|olmasin|sakın|sakin|(?<!\p{L})dur(?!\p{L})|henüz değil|henuz degil|şimdilik değil|simdilik degil|(?<!\p{L})bekle(?!\p{L})|(?<!\p{L})bırak(?!\p{L})"""),
        proposal = Regex("""(?:yım|yim|ım|im|ayım|eyim|layım|leyim)\s+(?:mı|mi)|olur mu|ister misin|ister misiniz|ister mi(?![\p{L}])|öneririm|öneriyorum|tavsiye ederim|ne dersin|ne dersiniz|nasıl olur|güzel olur|iyi olur|faydalı olur|abilirim|abilir miyim|abilir miyiz|hatırlayayım mı|kaydedeyim mi|not alayım mı|ekleyeyim mi|alayım mı"""),
    )

    // العربية:نعم、بلى、أجل、حسنا、طيب、تمام、موافق、أكيد、حاضر、لا مشكلة / لا、لن、لا داعي、إلغاء、توقف、خطأ、لكن、انسَ / هل、أقترح、يمكنني、ما رأيك
    private val ar = Confirmations(
        name = "ar",
        prepare = { AR_DIACRITICS.replace(it, "") },
        yes = Regex("""^(?:نعم|بلى|[أإآٱا]جل|حسنا|طيب|تمام|موافق|[أإآٱا]وافق|بالت[أإآٱا]كيد|[أإآٱا]كيد|ماشي|تفضل|حاضر|بكل سرور|لا مشكلة|ولا يهمك)(?=$|[\s،,.!؟?…])"""),
        no = Regex("""(?:^|[\s،,.!؟?])[وف]?لا(?![\p{L}]|\s*(?:مشكلة|بأس|باس|تقلق|خلاف))|(?<!\p{L})لن(?!\p{L})|(?<!\p{L})بدون(?!\p{L})|(?<!\p{L})بلا(?!\p{L})|لا داعي|لا حاجة|لا تقم|لا تفعل|[أإآٱا]لغاء|توقف|خط[أإآٱا]|غير صحيح|غير صحيحة|ليس صحيح|لكن|ولكن|انس(?:[أإآٱا]|ى|ي|اه|ها|ه)?(?![\p{L}])|ليس [أإآٱا]لآن|ليس الان|[أإآٱا]لآن لا|الان لا|لم لا"""),
        proposal = Regex("""[وف]?هل(?![\p{L}])|[أإآٱا]قترح|اقتراح|[أإآٱا]رى [أإآٱا]ن|[أإآٱا]رى من|من ال[أإآٱا]فضل|يفضل|[أإآٱا]نصح|يمكنني|[أإآٱا]ستطيع|استطيع|ب[أإآٱا]مكاني|بامكاني|ما ر[أإآٱا]يك|ماذا عن|كيف لو|[أإآٱا]ذا [أإآٱا]ردت|في ر[أإآٱا]يي|من الجيد|من المفيد"""),
    )

    // فارسی:بله、آره、باشه、حتما、خوبه、درسته / نه、نکن、یادت نباشه、لغو、اما、ولی、فراموش کن / می‌توانم、می‌خواهی、پیشنهاد、آیا、بسپارم
    private val fa = Confirmations(
        name = "fa",
        prepare = { it.replace('\u200C', ' ') },
        yes = Regex("""^(?:بله|آره|اره|باشه|حتما|حتماً|خوبه|درسته|درست است|قبول|قبول کردم|اوکی|اوکیه|لطفا|ادامه بده|مشکلی نیست|بی مشکل)(?=$|[\s،,.!؟?…])"""),
        no = Regex("""(?<!\p{L})نه(?!\p{L})|نکن(?:ید|م|ید لطفا)?|یادت(?:ون)? نباش(?:ه|د)|(?<!\p{L})لغو(?!\p{L})|(?<!\p{L})توقف(?!\p{L})|(?<!\p{L})غلط(?!\p{L})|(?<!\p{L})اشتباه(?!\p{L})|درست نیست|(?<!\p{L})اما(?!\p{L})|(?<!\p{L})ولی(?!\p{L})|فراموش(?:ش)? کن|لازم نیست|نیازی نیست|هنوز نه|(?<!\p{L})الان(?!\p{L}) نه|(?<!\p{L})الآن(?!\p{L}) نه|بهتره نه"""),
        proposal = Regex("""می\s*تونم|می\s*توانم|بتوانم|می\s*خوای|می\s*خواهی|پیشنهاد|نظرت\s+(?:چیه|چطور)|بهتره|بهتر است|(?<!\p{L})آیا(?!\p{L})|بسپارم|ذخیره\s+کنم|یادت\s+باشه\s*\?|می\s*تونی یادت|می\s*تونید یادت"""),
    )

    // Tiếng Việt:vâng、dạ、được、đúng rồi、đồng ý、ổn / không、chưa、đừng、thôi、nhưng、quên đi / có thể、có muốn、không?、nhé?、được không
    private val vi = Confirmations(
        name = "vi",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:vâng|dạ|được(?!\s*(?:không|chưa|gì|bao giờ|đâu))(?![\p{L}])|đúng rồi|đúng vậy|đúng(?![\p{L}])|đồng ý|yes(?![\p{L}])|ừ|ừm|hoàn toàn đồng ý|tất nhiên|chắc chắn rồi|chắc chắn|ổn|không vấn đề gì|không sao|hay đấy|hay quá|tốt đấy|quá tốt|đúng cái rồi|cứ làm đi|làm đi|được rồi)(?=$|[\s,;:!.?…])"""),
        no = Regex("""không(?!\s+(?:vấn đề|sao|có gì|có vấn đề|ngại))(?![\p{L}])|chưa|đừng|chớ|^thôi(?=$|[\s,.!?])|hủy|huỷ|dừng|sai(?![\p{L}])|nhưng|tuy nhiên|thế nhưng|quên đi|thôi khỏi|để sau|bỏ đi|chưa muốn"""),
        proposal = Regex("""có thể|có muốn|có nên|đề xuất|gợi ý|nên nhớ|nên lưu|nên ghi|không\s*(?:[?？.]|$)|nh(?:é|è|nha|nhỉ)\s*(?:[?？]|$)|chứ\s*(?:[?？]|$)|được không|hay không|bạn nghĩ|bạn thấy|mình lưu|mình nhớ|mình ghi|tôi lưu|tôi nhớ|tôi ghi"""),
    )

    // Bahasa Indonesia:iya、ya、boleh、silakan、tentu、setuju、benar / tidak、jangan、belum、tapi、batal、salah / apakah、maukah、saya bisa、sebaiknya、bagaimana kalau
    private val id = Confirmations(
        name = "id",
        prepare = { it.lowercase() },
        yes = Regex("""^(?:iya|ya(?=$|[,.;:!?…])|boleh(?=$|[,.;:!?…])|silakan|silahkan|monggo|ok(?:ay)?(?![\p{L}])|oke(?![\p{L}])|tentu|setuju|sepakat|pasti|benar|betul|sudah benar|sip|mantap|yoi|lanjut|lanjutkan)(?=$|[\s,;:!.?…])"""),
        no = Regex("""tidak|nggak|gak(?![\p{L}])|bukan|jangan|belum|tak perlu|tapi|namun|tetapi|batal|batalkan|berhenti|stop|salah|keliru|lupakan|nanti saja|kecuali"""),
        proposal = Regex("""apakah|maukah|inginkah|mau\s+(?:saya|aku|kami)|saya bisa|saya dapat|sarankan|saran saya|sebaiknya|baiknya|mungkin baiknya|mungkin lebih baik|bagaimana kalau|gimana kalau|bagaimana jika|gimana jika|boleh saya|boleh aku|akan saya|saya akan|saya usulkan|usul saya"""),
    )

    private val blocks = listOf(zhEn, zhHant, ja, ko, ru, es, pt, tr, ar, fa, vi, id)

    /** 各文字的问号:助手的回答里带一个就算提问。 */
    private const val QUESTIONS = "?？؟"

    /** 这句话是不是以明确肯定开头。 */
    fun confirms(text: String): Boolean = blocks.any { it.yes.containsMatchIn(it.prepare(text)) }

    /** 这句话里有没有否定、纠错或「先别」。 */
    fun negates(text: String): Boolean = blocks.any { it.no.containsMatchIn(it.prepare(text)) }

    /** 助手上一轮的回答是不是建议或提问:带问号,或有某种语言里建议、提问的说法。 */
    fun isProposal(text: String): Boolean =
        text.any { it in QUESTIONS } || blocks.any { it.proposal.containsMatchIn(it.prepare(text)) }

    /** 有哪几块(语言代码),测试里钉住清单用。 */
    internal val languages: List<String> get() = blocks.map { it.name }
}
