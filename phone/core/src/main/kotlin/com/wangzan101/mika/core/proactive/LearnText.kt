package com.wangzan101.mika.core.proactive

import com.wangzan101.mika.core.learn.memory.SensitiveFilter
import java.text.Normalizer

/**
 * 归纳出来要落盘的文字(句子、话题名、联系人的显示名)共用的几样处理。网址、单号、电话照原样留着:
 * 用户以后要找的正是这些;只挡登录用的凭据([sensitive])。
 */
internal object LearnText {
    fun nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

    /**
     * 归纳出来要落盘的文字(句子、话题名、联系人的显示名)过不过敏感信息这一关:主程序的 [SensitiveFilter] 之外,
     * 再查它不认的登录凭据写法([authCode])。命中的整条不要。[full] 是清洗过、没截短的整段。
     */
    fun sensitive(full: String): Boolean = SensitiveFilter.hit(full) != null || authCode(nfkc(full))

    // 字符集不以冒号开头(「[:」在安卓的正则引擎里可能被读成具名字符类的开头),冒号放到后面
    /**
     * 一份归纳的一句概述落盘前:清洗成一行;过不了敏感信息这一关的整句不要(返回 null);截到长度上限
     * (主要是中日韩文字的 [LearnTuning.BRIEF_MAX_CJK],别的 [LearnTuning.BRIEF_MAX])。空的为 null。
     */
    fun brief(raw: String): String? {
        val full = NoticeFilter.clean(raw, 1_000)
        if (full.isEmpty() || sensitive(full)) return null
        val max = if (mostlyCjk(full)) LearnTuning.BRIEF_MAX_CJK else LearnTuning.BRIEF_MAX
        // 按字(码点)数,不按 UTF-16 单位:五十个汉字就是五十个
        val end = if (full.codePointCount(0, full.length) <= max) full.length else full.offsetByCodePoints(0, max)
        return full.substring(0, end).trim().ifEmpty { null }
    }

    /** 文字里中日韩的字(汉字、假名、谚文)占三成以上。 */
    private fun mostlyCjk(s: String): Boolean {
        var cjk = 0
        var total = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (!Character.isWhitespace(cp)) {
                total++
                val script = Character.UnicodeScript.of(cp)
                if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA ||
                    script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HANGUL) cjk++
            }
            i += Character.charCount(cp)
        }
        return total > 0 && cjk * 10 >= total * 3
    }

    // 数字一律写 \p{Nd}(各种文字的十进制数字,电脑上的 JVM 和安卓上意思一样),不写 \d;空白只认空格和制表符
    // (文字进来之前已经清洗成一行)。不开忽略大小写(JVM 上默认只管 ASCII):先整段转小写,词表全用小写写。
    private const val CODE = "(?:[a-z]{1,3}-)?\\p{Nd}{4,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}"
    private const val GAP = "[ \t:：=,，是为為叫(（\\[【「『《“\"]{0,4}(?:(?:is|was|are|es|é)[ \t]*[：:]?[ \t]*)?"
    // 密码这一类后面跟的可以是字母数字混着的(「密碼 abc12345」),但得带数字:不然拉丁字母的语言里后面随便一个词都算
    private const val SECRET = "(?=[a-z0-9]*\\p{Nd})[a-z0-9]{4,}"

    // [SensitiveFilter] 不认的「用来登录、确认身份的码」的叫法。只收这一类:取件码、兑换码、邀请码、邮编这些不是凭据,不在这里。
    private const val AUTH_WORDS =
        "登录码|登陆码|登入码|确认码|认证码|授权码|短信码|随机码|注册码|绑定码|核验码|交易码|提现码|" +
            "驗證碼|校驗碼|動態碼|安全碼|登錄碼|登入碼|確認碼|認證碼|授權碼|簡訊碼|隨機碼|註冊碼|綁定碼|" +
            "認証コード|確認コード|認証番号|暗証番号|セキュリティコード|" +
            "인증번호|인증 ?코드|보안 ?코드|확인 ?코드|" +
            "c[oó]digo de (?:verificaci[oó]n|verificação|seguridad|segurança|confirmaci[oó]n|confirmação|acceso|acesso)|" +
            "код (?:подтверждения|проверки|доступа|авторизации|для входа)|проверочный код|" +
            "kode (?:verifikasi|otp|keamanan|konfirmasi|login|masuk)|" +
            "رمز التحقق|رمز التأكيد|رمز الدخول|کد تایید|کد تأیید|کد ورود"
    // 「密码」在 [SensitiveFilter] 不认的写法和语言里的说法
    private const val PASSWORD_WORDS =
        "密碼|ワンタイムパスワード|パスワード|パスコード|비밀번호|contraseña|senha|пароль|kata sandi|كلمة المرور|رمز عبور"
    private val AUTH_THEN_CODE = Regex("(?:$AUTH_WORDS)$GAP(?:$CODE)")
    private val PASSWORD_THEN_SECRET = Regex("(?:$PASSWORD_WORDS)$GAP$SECRET")
    private val CODE_THEN_AUTH =
        Regex("(?<!\\p{Nd})\\p{Nd}{4,}[ \t]*(?:就是|是|为|為)(?:你的|您的|我的)?[ \t]*(?:$AUTH_WORDS|$PASSWORD_WORDS)")
    private val SPACES = Regex("[ \t]+")

    // 英文里单说一个 code:前面那个词说明它不是凭据的(zip code、error code…)不算。中间有冒号、等号、is 的,4 位就算;
    // 只隔着空格的要 5 位以上——4 位的多半是年份(「… of Code 2026」)
    private val ENGLISH_CODE = Regex(
        "(?<![a-z])codes?(?![a-z])(?:[ \t]*(?:[：:=]|(?:is|was)(?![a-z])[ \t]*[：:]?)[ \t]*(?:$CODE)" +
            "|[ \t]{1,2}(?:(?:[a-z]{1,3}-)?\\p{Nd}{5,}|\\p{Nd}{3}[ -]\\p{Nd}{3,4}))",
    )
    private val CODE_IS_YOUR = Regex("(?<!\\p{Nd})\\p{Nd}{4,} is (?:your|the) (?:[a-z-]+ ){0,3}?code(?![a-z])")
    private val NOT_AUTH = setOf(
        "zip", "postal", "post", "area", "country", "dial", "error", "status", "exit", "return", "response", "http",
        "promo", "promotion", "coupon", "discount", "voucher", "invite", "invitation", "referral",
        "pickup", "collection", "tracking", "booking", "reservation", "order", "product", "item", "model",
        "qr", "bar", "source", "color", "colour", "dress", "course", "class", "room", "gate", "door",
    )

    /**
     * 像不像带着一个登录凭据:「登录码 482913」「482913 是你的登录码」「Your code is 482913」这类——凭据的叫法紧挨着
     * 一个 4 位以上的码(中间只许很短的连接)。[nfkc] 是统一过全半角的文字。只是字面上能查的一部分,不是保证。
     */
    fun authCode(nfkc: String): Boolean {
        val t = nfkc.lowercase()
        if (AUTH_THEN_CODE.containsMatchIn(t) || PASSWORD_THEN_SECRET.containsMatchIn(t) || CODE_THEN_AUTH.containsMatchIn(t)) return true
        // 码中间夹着空格的(「登录码 4 8 2 9 1 3」):去掉空白再查一遍。只对「码」的叫法:密码那一条后面认的是字母数字,
        // 去掉空白会把后面的整句话并成一个词(「senha alterada em 12 de …」);英文的 code 要看前一个词,也不能并
        val compact = SPACES.replace(t, "")
        if (AUTH_THEN_CODE.containsMatchIn(compact)) return true
        if (ENGLISH_CODE.findAll(t).any { wordBefore(t, it.range.first) !in NOT_AUTH }) return true
        return CODE_IS_YOUR.findAll(t).any { m ->
            val at = m.value.lastIndexOf("code")
            wordBefore(t, m.range.first + at) !in NOT_AUTH
        }
    }

    /** [index] 前面紧挨着的那个英文词(隔着空格或连字符),没有为空串。 */
    private fun wordBefore(s: String, index: Int): String {
        var end = index
        while (end > 0 && (s[end - 1] == ' ' || s[end - 1] == '-' || s[end - 1] == '\t')) end--
        var start = end
        while (start > 0 && s[start - 1] in 'a'..'z') start--
        return s.substring(start, end)
    }
}
