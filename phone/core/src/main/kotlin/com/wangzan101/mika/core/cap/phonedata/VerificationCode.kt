package com.wangzan101.mika.core.cap.phonedata

/**
 * 从一条短信里找验证码:先找「验证码/校验码/动态码/code/OTP」这类字旁边的 4–8 位数字(前后都认);
 * 没有这类字的短信不算验证码短信。phone_data_read kind=sms_code 用它挑出最新一条验证码短信。
 */
object VerificationCode {
    private const val WORDS = "验证码|校验码|动态码|动态密码|确认码|安全码|登录码|verification code|security code|one-time code|passcode|code|OTP"
    private val keyword = Regex("(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val after = Regex("(?:$WORDS)[^0-9]{0,12}?(?<![0-9])([0-9]{4,8})(?![0-9])", RegexOption.IGNORE_CASE)
    private val before = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])[^0-9]{0,12}?(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val number = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")

    fun find(body: String): String? {
        if (!keyword.containsMatchIn(body)) return null
        after.find(body)?.let { return it.groupValues[1] }
        before.find(body)?.let { return it.groupValues[1] }
        return number.find(body)?.groupValues?.get(1)
    }
}
