package com.wangzan101.mika.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 跨轮确认在各界面语言里的说法(说法表在 [MemoryConfirmations])。每句后面是中文对照。
 * 肯定和否定都经真的 [UserUtterances.addPreviousConfirmation] 和 [containsMemoryQuote] 判:登记上了,引文才能出自那条确认。
 */
class MemoryConfirmationsTest {
    /** 上一轮用户答 [text]、再上一轮助手说 [proposal] 时,那条回答登记没登记上。 */
    private fun registered(text: String, proposal: String): Boolean {
        val said = UserUtterances().apply { addPreviousConfirmation(text, proposal, "succeeded"); add("记下来") }
        return said.containsMemoryQuote(text.trim())
    }

    private val ask = "要不要记住这个地址?" // 助手的提问,各语言通用(带问号)

    /** 以肯定开头、整句没有否定:登记得上。 */
    private fun yes(proposal: String = ask, vararg texts: String) = texts.forEach { assertTrue(it, registered(it, proposal)) }

    /** 普通陈述、请求、疑问:不以肯定开头,登记不上。 */
    private fun notYes(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertFalse("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    /** 有否定、纠错或「先别」:不登记。 */
    private fun no(vararg texts: String) = texts.forEach { assertTrue("negates: $it", MemoryConfirmations.negates(it)); assertFalse("registered: $it", registered(it, ask)) }

    /** 以肯定开头、后面有否定:不登记。 */
    private fun mixed(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertTrue("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    /** 这些话里没有否定。 */
    private fun clean(vararg texts: String) = texts.forEach { assertFalse("negates: $it", MemoryConfirmations.negates(it)) }

    private fun proposals(vararg texts: String) = texts.forEach { assertTrue("proposal: $it", MemoryConfirmations.isProposal(it)) }

    private fun notProposals(vararg texts: String) = texts.forEach { assertFalse("proposal: $it", MemoryConfirmations.isProposal(it)) }

    @Test fun languages() {
        assertEquals(listOf("zh-en", "zh-Hant", "ja", "ko", "ru", "es", "pt", "tr", "ar", "fa", "vi", "id"), MemoryConfirmations.languages)
    }

    // 中英文:原来在 UserUtterances 里的三条正则原样搬来,行为不变
    @Test fun chineseAndEnglishUnchanged() {
        yes("我建议把这个地址记下来,你觉得怎么样?", "好的,记住吧", "嗯，好的，知微", "好的，我家住张江路100号", "可以")
        yes("Shall I remember your address?", "Sure", "Okay, got it", "Yes, please remember it")
        notYes("要不要记住这个地址?", "我家住张江路100号", "记住这个地址", "My address is Zhangjiang 100")
        no("不用了，谢谢", "好的，不过先别记", "Sure, but not the office one", "Stop")
        mixed("要不要记住这个地址?", "好的，不过先别记")
        proposals("我建议把这个地址记下来", "Shall I remember your address?", "I can remember it for you")
        notProposals("已为你保存地址。", "I have saved your address.")
    }

    @Test fun traditionalChinese() {
        val askHant = "我建議把這個地址記下來" // 我建议把这个地址记下来(没有问号的建议)
        yes(askHant, "好的，我住在張江路100號", "可以", "對，地址是張江路100號", "沒錯", "沒問題") // 好的 / 可以 / 对 / 没错 / 没问题
        notYes(askHant, "我住在張江路100號", "記住這個地址") // 我住在张江路100号 / 记住这个地址
        no("不用了，謝謝", "別記這個", "還是不要記") // 不用了，谢谢 / 别记这个 / 还是不要记
        mixed(askHant, "好的，不過先不要記") // 好的，不过先不要记
        clean("好的，我住在張江路100號")
        proposals("我建議把這個地址記下來", "要不要我記住這個地址", "需不需要記住", "我可以幫你記住") // 我建议… / 要不要我记住… / 需不需要记住 / 我可以帮你记住
        notProposals("我已經記住這個地址了") // 我已经记住这个地址了
    }

    @Test fun japanese() {
        val askJa = "住所を覚えておきましょうか。" // 要我把住址记下来吗？(没有问号的提问)
        yes(askJa,
            "はい、住所は張江路100号です", // 是，住址是张江路100号
            "はい、お願いします", "はいお願いします", // 是，拜托了
            "ええ、そうです", // 是的，是这样
            "うん、覚えといて", // 嗯，帮我记着
            "ぜひお願いします", // 一定拜托了
            "お願いします", // 拜托了
            "いいですよ", // 可以哦
            "わかりました", // 我知道了
            "あ、はい、それでお願いします", // 啊，是，那就拜托了
        )
        notYes(askJa,
            "住所は張江路100号です", // 住址是张江路100号
            "覚えないでください", // 请不要记
            "いいです", // 不用了(可能是婉拒)
            "それでいいですか？", // 那样就可以吗？
            "覚えておいてください", // 请帮我记着
        )
        no("いいえ、違います", // 不，不对
            "覚えないでください", // 请不要记
            "結構です", // 不用了
            "要らない", // 不需要
            "やめてください", // 请停下
            "忘れてください", // 请忘掉
        )
        mixed(askJa, "はい、でも住所は違います") // 是，但住址不对
        clean("はい、それでいいですよ", // 是，那样就可以
            "はい、間違いないです。覚えてください", // 是，没错。请记住
            "住所は間違いなく張江路100号です", // 住址确实是张江路100号
        )
        proposals("住所を覚えておきましょうか。", "覚えておいたほうがいいですか？", "覚えておくことはできます。", "住所を覚えておきましょう。", "住所は張江路100号ですか？")
        notProposals("住所を覚えました。", "承知しました。", "わかりました。")
    }

    @Test fun korean() {
        val askKo = "주소를 기억해 둘까요?" // 要我把住址记下来吗？
        yes(askKo,
            "네, 주소는 장강로 100호예요", // 是，住址是张江路100号
            "예, 기억해 주세요", // 是，请记住
            "좋아요", // 好
            "그래요, 기억해 주세요", // 好的，请记住
            "부탁드려요", // 拜托了
            "물론이죠", // 当然
            "맞아요, 장강로 100호 맞아요", // 对，是张江路100号没错
        )
        notYes(askKo, "주소는 장강로 100호예요", "기억해 주세요", "어? 뭐라고요?") // 住址是张江路100号 / 请记住 / 什么？你说什么？
        no("아니요, 아니에요", // 不是
            "하지 마세요", // 请不要
            "기억하지 마세요", // 请不要记
            "필요 없어요", // 不需要
            "그만둬요", // 算了吧
            "아직은요", // 现在还不用
        )
        mixed(askKo, "네, 하지만 주소가 달라요") // 是，但住址不一样
        clean("네, 주소는 장강로 100호예요", "네, 잊지 마세요", "네, 그만큼은 기억해 주세요") // 是，请别忘了 / 是，这个程度请记住
        proposals("주소를 기억해 둘까요?", "제가 기억해 둘게요.", "기억해 두면 좋을 것 같아요.", "원하시면 기억해 드릴게요.")
        notProposals("주소를 기억해 두었어요.") // 已经记住住址了
    }

    @Test fun russian() {
        val askRu = "Могу запомнить ваш адрес." // 我可以记住您的地址(没有问号的建议)
        yes(askRu,
            "Да, адрес — Чжанцзянлу 100", // 是，地址是张江路100号
            "Конечно", // 当然
            "Давайте", // 好啊
            "Хорошо, запомните", // 好，记下来吧
            "Согласен", // 同意
            "Всё верно", // 全都对
        )
        notYes(askRu, "Мой адрес Чжанцзянлу 100", "Запомните мой адрес", "Да ну тебя") // 我的地址是张江路100号 / 请记住我的地址 / 得了吧
        no("Нет, не надо", // 不，不用
            "Не сейчас", // 现在不行
            "Стой", // 等等
            "Забудь", // 忘了吧
            "Пока нет", // 先不用
            "Спасибо, не надо", // 谢谢，不用了
        )
        mixed(askRu, "Да, но адрес другой") // 是，但地址是另一个
        clean("Да, адрес совпадает", "Да, конечно, запомните") // 是，地址对得上 / 是，当然，记下来吧
        proposals("Могу запомнить ваш адрес.", "Хотите, я запомню адрес?", "Предлагаю сохранить адрес.", "Стоит ли запомнить адрес?", "Мне запомнить это?")
        notProposals("Я запомнил ваш адрес.", "Адрес сохранён.") // 我记住了您的地址 / 地址已保存
    }

    @Test fun spanish() {
        val askEs = "Puedo recordar tu dirección." // 我可以记住你的地址(没有问号的建议)
        yes(askEs,
            "Sí, vivo en la calle Zhangjiang 100", // 是，我住在张江路100号
            "Si, claro", // 是，当然(没打重音的 sí)
            "Vale", // 好
            "Claro", // 当然
            "De acuerdo", // 同意
            "Perfecto", // 很好
            "Me parece bien", // 我觉得可以
            "Correcto", // 对
            "Claro que sí, guárdalo", // 当然可以，存下来吧
        )
        notYes(askEs, "Si puedes, recuérdalo", "Vivo en la calle Zhangjiang 100", "Recuerda mi dirección") // 如果可以的话帮我记着(没有重音的 si 是「如果」)/ 我住在… / 记住我的地址
        no("Mejor no", // 还是不要
            "Todavía no", // 现在还不用
            "Olvídalo", // 忘了吧
            "Ahora no", // 现在不行
            "Espera", // 等等
        )
        mixed(askEs, "Sí, pero no la guardes") // 是，但先别存
        clean("Sí, exactamente") // 是，正是
        proposals("Puedo recordar tu dirección.", "¿Quieres que recuerde tu dirección?", "Te sugiero guardarla.", "¿Qué te parece si la guardo?", "Sería buena idea guardarla.")
        notProposals("He guardado tu dirección.", "Tu dirección está guardada.") // 我已经存了你的地址 / 你的地址已保存
    }

    @Test fun portuguese() {
        val askPt = "Posso guardar a tua morada." // 我可以存下你的地址(没有问号的建议)
        yes(askPt,
            "Sim, moro na rua Zhangjiang 100", // 是，我住在张江路100号
            "Claro", // 当然
            "Com certeza", // 确定
            "De acordo", // 同意
            "Tá bom", // 好的
            "Está bem", // 好
            "Pode guardar", // 可以存
            "Sem problema", // 没问题
        )
        notYes(askPt, "Moro na rua Zhangjiang 100", "Guarda a minha morada", "Pode ser") // 我住在张江路100号 / 存下我的地址 / 可以是吧(也可能是「回头再说」)
        no("Não", "Melhor não", "Esquece", "Ainda não", "Por enquanto não") // 不 / 还是不要 / 算了吧 / 现在还不用 / 暂时不用
        mixed(askPt, "Sim, mas mais tarde") // 是，但晚点再说
        clean("Sim, moro na rua Zhangjiang 100")
        proposals("Posso guardar a tua morada.", "Queres que eu guarde a morada?", "Quer que eu lembre a morada?", "Que tal eu guardar isso?")
        notProposals("Guardei a tua morada.", "A morada está guardada.") // 我存下了你的地址 / 地址已保存
    }

    @Test fun turkish() {
        val askTr = "Kaydedeyim mi" // 要我存下来吗？(没有问号的提问)
        yes(askTr,
            "Evet, adresim Zhangjiang Caddesi 100", // 是，我的地址是张江路100号
            "Tabii", "Tabi ki", // 当然
            "Tamam", // 好
            "Olur", // 可以
            "Elbette", // 当然
            "Peki", // 好吧
            "Doğru", // 对
        )
        notYes(askTr, "Olur mu?", "Adresim Zhangjiang Caddesi 100") // 可以吗？/ 我的地址是张江路100号
        no("Hayır", // 不
            "Yapma", // 别做
            "Gerek yok", // 不需要
            "Unut", // 忘了吧
            "Olmaz", // 不行
            "Dur", // 等等
            "Şimdilik değil", // 现在先不用
        )
        mixed(askTr, "Evet ama sonra") // 是，但等会儿再说
        clean("Evet, adresim Zhangjiang Caddesi 100")
        proposals("Kaydedeyim mi?", "Adresinizi hatırlayayım mı?", "Hatırlayabilirim.", "İster misiniz?", "Bunu kaydedeyim mi")
        notProposals("Adresinizi kaydettim.", "Tamam, kaydoldu.") // 我存下了您的地址 / 好，已保存
    }

    @Test fun arabic() {
        val askAr = "هل أحفظ هذا العنوان" // 要我存下这个地址吗？(没有问号的提问,«هل» 是疑问词)
        yes(askAr,
            "نعم، عنواني هو تشانغجيانغ 100", // 是，我的地址是张江路100号
            "بلى", // 是的
            "أجل", // 是
            "حسناً، احفظه", // 好，存下来吧(带发音符号)
            "طيب", // 好
            "تمام", // 好
            "موافق", // 同意
            "أكيد", // 当然
            "حاضر", // 好的
            "لا مشكلة، احفظه", // 没问题，存下来吧
            "نَعَمْ، عَنْوانِي هُوَ تْشَانْغْجِيَانْغ", // 是，我的地址是张江路(整句带发音符号)
        )
        notYes(askAr, "عنواني هو تشانغجيانغ 100") // 我的地址是张江路100号
        no("لا", // 不
            "لا داعي", // 没必要
            "لن أفعل", // 我不会做的
            "إلغاء", // 取消
            "انسَ ذلك", // 忘了吧
            "ليس الآن", // 现在不行
            "بدون", // 不要
        )
        mixed(askAr, "نعم، لكن لا تحفظ العنوان") // 是，但不要存这个地址
        mixed("هل أحفظ هذا العنوان؟", "حسناً، لا تحفظ") // 好，但不要存(阿拉伯文问号 «؟» 也算提问)
        clean("نعم، عنواني هو تشانغجيانغ 100", "لا مشكلة، احفظه", "نعم، هذا صحيح") // 是，这是对的
        proposals("هل أحفظ هذا العنوان؟", "هل أحفظ هذا العنوان", "أقترح أن أحفظ العنوان.", "يمكنني حفظ العنوان.")
        notProposals("حفظت العنوان.", "تم حفظ العنوان.") // 我存下了地址 / 地址已保存
    }

    @Test fun persian() {
        val askFa = "بهتره آدرس را یادت باشه." // 你最好记住这个地址(没有问号的建议)
        yes(askFa,
            "بله، آدرسم چانگجیانگ ۱۰۰ است", // 是，我的地址是张江路100号
            "آره", // 是
            "باشه", // 好
            "حتماً", // 一定
            "خوبه", // 好
            "درسته", // 对
            "قبول", // 同意
            "مشکلی نیست", // 没问题
        )
        notYes(askFa, "آدرسم چانگجیانگ ۱۰۰ است") // 我的地址是张江路100号
        no("نه", // 不
            "نکن", // 别做
            "یادت نباشه", // 别记着
            "لغو", // 取消
            "فراموش کن", // 忘了吧
            "لازم نیست", // 不需要
            "الان نه", // 现在不行
        )
        mixed(askFa, "بله، اما یادت نباشه") // 是，但别记着
        mixed(askFa, "باشه ولی یادت نباشه") // 好，但别记着
        clean("بله، آدرسم چانگجیانگ ۱۰۰ است", "بله، خانه‌ات چانگجیانگ ۱۰۰ است") // 是，你家在张江路100号(带零宽连接符)
        proposals("می‌توانم آدرس را به خاطر بسپارم.", "آیا می‌خواهی آدرس را یادت باشد؟", "بهتره آدرس را یادت باشه.", "این آدرس رو به خاطر بسپارم")
        notProposals("آدرس را به خاطر سپردم.", "به خاطر داشتن آدرس مهم است.") // 我记住了这个地址 / 记住地址很重要
    }

    @Test fun vietnamese() {
        val askVi = "Lưu lại nhé" // 我存下来哦(没有问号的提问)
        yes(askVi,
            "Vâng, địa chỉ của mình là Zhangjiang 100", // 是，我的地址是张江路100号
            "Dạ", // 是
            "Được", // 可以
            "Đúng rồi", // 对
            "Đồng ý", // 同意
            "Ổn", // 没问题
            "Hay đấy", // 不错
            "Ổn, nhớ giúp nhé", // 没问题，帮我记着哦
        )
        notYes(askVi, "Địa chỉ của mình là Zhangjiang 100", "Được không?", "Cứ nhớ đi", "Vang, ban nho giup dia chi nha") // 我的地址是… / 可以吗？/ 记下来吧 / 没打声调符号的「是，帮我记下地址」
        no("Không", "Chưa", "Đừng", "Thôi", "Quên đi", "Chưa cần", "Bỏ đi") // 不 / 还没 / 别 / 算了 / 忘了吧 / 还不用 / 去掉吧
        mixed(askVi, "Vâng, nhưng để sau") // 是，但等会儿再说
        clean("Không vấn đề gì", "Đúng rồi, hãy nhớ giúp") // 没问题 / 对，帮我记着
        proposals("Mình có thể nhớ địa chỉ này.", "Mình nên nhớ địa chỉ này không?", "Lưu lại nhé", "Được không")
        notProposals("Mình đã lưu địa chỉ.", "Địa chỉ đã được lưu.") // 我已经存了地址 / 地址已保存
    }

    @Test fun indonesian() {
        val askId = "Mau saya catat?" // 要我记下来吗？
        yes(askId,
            "Iya, alamat saya Zhangjiang 100", // 是，我的地址是张江路100号
            "Ya, catat", // 是，记下来
            "Boleh", "Boleh, catat", // 可以 / 可以，记下来
            "Silakan catat", // 请记下来
            "Tentu", // 当然
            "Setuju", // 同意
            "Benar", // 对
            "Sip", // 好嘞
            "Mantap", // 很好
        )
        notYes(askId,
            "Boleh tolong catat alamat saya?", // 可以帮我记下地址吗？(「boleh」 后面还有别的话,是请求不是肯定)
            "Yang tadi jangan dicatat", // 刚才那个不要记
            "Alamat saya Zhangjiang 100", // 我的地址是张江路100号
            "Mas, tolong catat alamatnya", // 哥，帮我把地址记下来(「Mas」 是称呼)
        )
        no("Tidak", "Jangan", "Belum", "Batal", "Salah", "Nanti saja", "Lupakan saja") // 不 / 别 / 还没 / 取消 / 错了 / 等会儿再说 / 忘了吧
        mixed(askId, "Iya, tapi jangan alamat kantor") // 是，但公司地址不要记
        clean("Iya, alamat saya Zhangjiang 100")
        proposals("Apakah kamu ingin saya mencatatnya?", "Maukah saya catat?", "Saya bisa mencatat alamatmu.", "Sebaiknya alamat ini dicatat.", "Boleh saya catat?")
        notProposals("Saya sudah mencatat alamatmu.", "Alamat sudah tersimpan.") // 我已经记下了你的地址 / 地址已保存
    }

    /**
     * 每种语言(语言块)各一组:用户用那种语言肯定,助手上一轮用那种语言提议、没打问号,也要登记上。
     * 认提议不能只靠问号;新加一块语言,这里必须同时加上它的说法,否则第一条断言就报。
     */
    private val unpunctuatedNativeTurns: Map<String, Pair<List<String>, List<String>>> = mapOf(
        "zh-en" to (listOf("好的，我家住张江路100号", "Sure, it's Zhangjiang 100") to
            listOf("我建议把这个地址记下来", "I can remember it for you")),
        "zh-Hant" to (listOf("好的，我住在張江路100號", "沒錯") to
            listOf("我建議把這個地址記下來", "我可以幫你記住")),
        "ja" to (listOf("はい、住所は張江路100号です", "ええ") to
            listOf("住所を覚えておきましょう。", "覚えておくことはできます。")),
        "ko" to (listOf("네, 주소는 장강로 100호예요", "좋아요") to
            listOf("제가 기억해 둘게요.", "원하시면 기억해 드릴게요.")),
        "ru" to (listOf("Да, адрес — Чжанцзянлу 100", "Конечно") to
            listOf("Могу запомнить ваш адрес.", "Предлагаю сохранить адрес.")),
        "es" to (listOf("Sí, vivo en la calle Zhangjiang 100", "Claro") to
            listOf("Puedo recordar tu dirección.", "Te sugiero guardarla.")),
        "pt" to (listOf("Sim, moro na rua Zhangjiang 100", "Claro") to
            listOf("Posso guardar a tua morada.", "Sugiro guardar a morada.")),
        "tr" to (listOf("Evet, adresim Zhangjiang Caddesi 100", "Tamam") to
            listOf("Adresini kaydedeyim mi", "Hatırlayabilirim.")),
        "ar" to (listOf("نعم، عنواني هو تشانغجيانغ 100", "موافق") to // 是，我的地址是张江路100号 / 同意
            listOf("هل أحفظ هذا العنوان", "يمكنني حفظ العنوان.", "أقترح أن أحفظ العنوان.")), // 要我存下这个地址吗 / 我可以存下地址 / 我建议存下地址
        "fa" to (listOf("بله، آدرسم چانگجیانگ ۱۰۰ است", "باشه") to // 是，我的地址是张江路100号 / 好
            listOf("می‌توانم آدرس را ذخیره کنم.", "می‌توانم آدرس را به خاطر بسپارم.", "بهتره آدرس را یادت باشه.")), // 我可以存下地址 / 我可以记住地址 / 你最好记住地址
        "vi" to (listOf("Vâng, địa chỉ của mình là Zhangjiang 100", "Đồng ý") to
            listOf("Mình lưu địa chỉ này nhé", "Mình có thể nhớ địa chỉ này.")),
        "id" to (listOf("Iya, alamat saya Zhangjiang 100", "Setuju") to
            listOf("Saya bisa mencatat alamat ini.", "Sebaiknya alamat ini dicatat.")),
    )

    @Test fun everyLanguageRegistersAnUnpunctuatedNativeProposal() {
        assertEquals(MemoryConfirmations.languages.toSet(), unpunctuatedNativeTurns.keys)
        for ((lang, turns) in unpunctuatedNativeTurns) {
            val (replies, proposals) = turns
            for (proposal in proposals) {
                assertFalse("$lang 的提议不该带问号: $proposal", proposal.any { it in "?？؟" })
                for (reply in replies) assertTrue("$lang: 「$reply」 ← 「$proposal」", registered(reply, proposal))
            }
        }
    }

    // 单字的肯定(行、예)登记得上,只是不足 2 个字不能当引文——那是引文原有的规矩,不是没认出来
    @Test fun oneLetterConfirmationsAreRecognisedButTooShortToQuote() {
        for (text in listOf("行", "예", "응")) assertTrue(text, MemoryConfirmations.confirms(text))
        assertFalse(UserUtterances().apply { addPreviousConfirmation("行", ask, "succeeded") }.containsMemoryQuote("行"))
    }

    // 任一种语言的否定都否决,不问这句话是哪种语言
    @Test fun aNegationInAnyLanguageVetoes() {
        for (text in listOf("Yes, pero no lo guardes", "Sure, ama sonra", "Okay, nhưng để sau", "好的, tapi jangan", "はい、but not now", "네, no")) {
            assertTrue(text, MemoryConfirmations.negates(text))
            assertFalse(text, registered(text, ask))
        }
    }
}
