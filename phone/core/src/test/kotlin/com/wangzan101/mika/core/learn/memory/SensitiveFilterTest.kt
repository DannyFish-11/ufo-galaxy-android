package com.wangzan101.mika.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SensitiveFilterTest {
    @Test fun passwordWithDigitsHit() {
        assertEquals("password", SensitiveFilter.hit("支付密码是123456"))
        assertNotNull(SensitiveFilter.hit("门禁口令:8866"))
        assertNotNull(SensitiveFilter.hit("123456是我的密码"))
        assertNull(SensitiveFilter.hit("用户忘了密码时会找客服")) // 只有关键词,不带数字字母串
    }

    @Test fun verificationCodeHit() {
        assertNotNull(SensitiveFilter.hit("验证码 4821"))
        assertNotNull(SensitiveFilter.hit("信用卡 CVV 是 1234"))
        assertNotNull(SensitiveFilter.hit("PIN: 0000"))
    }

    @Test fun idNumberHit() {
        assertEquals("id_number", SensitiveFilter.hit("我的身份证 11010519491231002X"))
        assertEquals("id_number", SensitiveFilter.hit("证件号440308199001011239"))
    }

    @Test fun idFormatWithBadDateOrCheckDigitNotId() {
        assertNotEquals("id_number", SensitiveFilter.hit("单号 440308199001011234")) // 校验位不对
        assertNotEquals("id_number", SensitiveFilter.hit("单号 110105194913310021")) // 13 月
    }

    @Test fun fullWidthAndSpacedDigitsHit() {
        assertNotNull(SensitiveFilter.hit("验证码 1 2 3 4"))
        assertNotNull(SensitiveFilter.hit("支付密码是１２３４５６"))
        assertEquals("id_number", SensitiveFilter.hit("身份证１１０１０５１９４９１２３１００２Ｘ"))
    }

    @Test fun pinAndOtpNeedDigits() {
        assertNotNull(SensitiveFilter.hit("otp 552211"))
        assertNull(SensitiveFilter.hit("pin this note to the top"))
        assertNull(SensitiveFilter.hit("PIN: abcd"))
    }

    @Test fun luhnCardHit() {
        assertEquals("card_number", SensitiveFilter.hit("卡号 4111111111111111"))
        assertEquals("card_number", SensitiveFilter.hit("卡号 4111 1111 1111 1111"))
        assertEquals("card_number", SensitiveFilter.hit("卡号6222020200112233446")) // 19 位,过 Luhn
    }

    @Test fun nonLuhnLongNumberNotHit() {
        assertNull(SensitiveFilter.hit("订单号 4111111111111112"))
    }

    @Test fun phoneAndAddressAllowed() {
        assertNull(SensitiveFilter.hit("我手机号 13800138000"))
        assertNull(SensitiveFilter.hit("寄到浦东张江路 100 号"))
        assertNull(SensitiveFilter.hit("用户的妈妈在微信里备注为『老妈』,生日 1960-05-01"))
        assertNull(SensitiveFilter.hit("用户把便签置顶 pinned 了 2024 年的计划")) // pin 要整词
    }

    @Test fun apiKeyHit() {
        assertEquals("api_key", SensitiveFilter.hit("key 是 sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2"))
    }

    @Test fun englishVariantsHit() {
        assertNotNull(SensitiveFilter.hit("my password is hunter2"))
        assertNotNull(SensitiveFilter.hit("Passcode: 7788"))
        assertNotNull(SensitiveFilter.hit("the verification code was 552211"))
        assertNotNull(SensitiveFilter.hit("security code 998"+"7"))
    }

    @Test fun passwordWithSymbolsHit() {
        assertEquals("password", SensitiveFilter.hit("WiFi密码是 P@ssw0rd!"))
        assertNotNull(SensitiveFilter.hit("密码是 Abc@1234"))
        assertNotNull(SensitiveFilter.hit("密码是 my_pass123"))
        assertNotNull(SensitiveFilter.hit("密码是 'qwe!123'"))
        assertNotNull(SensitiveFilter.hit("P@ssw0rd!是我的密码"))
        assertNotNull(SensitiveFilter.hit("my password is C0rr3ct!Horse"))
    }

    @Test fun quotedPasswordHit() {
        assertNotNull(SensitiveFilter.hit("邮箱密码是 \"abc12345\""))
    }

    @Test fun symbolRulesDoNotFlagDescriptions() {
        assertNull(SensitiveFilter.hit("密码为 12-32 位")) // 纯数字带分隔符:说的是长度
        assertNull(SensitiveFilter.hit("password is n/a"))
        assertNull(SensitiveFilter.hit("密码是 \$DB_PASSWORD")) // 变量,不是密码本身
        assertNull(SensitiveFilter.hit("密码是 <your-password>"))
        assertNull(SensitiveFilter.hit("My password can't be reset online")) // 缩写里的撇号不算密码里的符号
    }

    // 以下三条是通用规则,不是个案:改宽、改窄正则时,任何一种写法坏了都会报出来

    /** 带符号的密码包在哪种引号里、关键词在前在后、中文英文,都要拦;引号种类不该决定拦不拦。 */
    @Test fun symbolPasswordInAnyQuoteHit() {
        val quotes = listOf("\"" to "\"", "'" to "'", "“" to "”", "‘" to "’", "「" to "」", "『" to "』")
        val secrets = listOf("abc!12345", "Mika_2024", "Home-5G#88", "p@ss-123", "zz!9yy8")
        for ((open, close) in quotes) for (secret in secrets) {
            val q = "$open$secret$close"
            for (text in listOf("密码是 $q", "WiFi密码是$q", "邮箱密码:$q", "my password is $q", "password: $q", "${q}是我的密码")) {
                assertEquals(text, "password", SensitiveFilter.hit(text))
            }
        }
    }

    /** 变量名、模板占位符、打码只是指代密码,不是密码本身:不论哪种写法都不拦。 */
    @Test fun placeholdersAreNotPasswords() {
        val placeholders = listOf(
            "\$DB_PASSWORD", "\${WIFI_PASS}", "<your-password>", "<hidden>", "%WIFI_PASS%", "{{wifi_password}}", "[REDACTED]", "******",
        )
        for (p in placeholders) for (text in listOf("密码是 $p", "WiFi密码为$p", "password: $p", "my password is $p")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }

    /** 只有数字和分隔符的一段说的是长度、规则,不是密码。 */
    @Test fun digitOnlyRangesAreDescriptions() {
        for (text in listOf("密码为 12-32 位", "密码是 1-2-3 位", "密码是 8~16 位", "密码为 6/8 位", "password is 8-64 characters")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }
}
