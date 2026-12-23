package com.wangzan101.mika.core.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeTest {
    /** 常见写法:码在关键字后面、前面,中英文都认;没有关键字的短信不算。 */
    @Test
    fun findsCodeNextToTheKeyword() {
        assertEquals("482913", VerificationCode.find("【淘宝】验证码482913，用于登录，5分钟内有效。"))
        assertEquals("7731", VerificationCode.find("【某银行】您的动态码为：7731，请勿泄露。"))
        assertEquals("590214", VerificationCode.find("590214是您的登录验证码，10分钟内有效【美团】"))
        assertEquals("123456", VerificationCode.find("Your verification code is 123456. It expires in 10 minutes."))
        assertEquals("88231", VerificationCode.find("G-88231 is your Google code."))
        assertNull(VerificationCode.find("【快递】您的包裹已到 12 号柜，取件请到 3 栋。"))
    }

    /** 账户尾号、时间这些别的数字不抢验证码。 */
    @Test
    fun prefersTheNumberByTheKeywordOverOtherNumbers() {
        assertEquals("246810", VerificationCode.find("【招商】尾号1234的账户登录验证码246810，2025年有效。"))
    }
}
