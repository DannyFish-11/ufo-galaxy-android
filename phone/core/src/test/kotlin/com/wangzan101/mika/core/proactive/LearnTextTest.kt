package com.wangzan101.mika.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnTextTest {
    private fun auth(s: String) = LearnText.authCode(LearnText.nfkc(s))

    @Test fun loginCodesUnderOtherNamesAreCaught() {
        listOf(
            "登录码 482913", "登录码482913", "登录码:482913", "登录码是 482913", "你的登陆码为 4829",
            "482913 是你的登录码", "授权码 A-482913", "确认码 482 913", "登录码 4 8 2 9 1 3",
            "登录码 ４８２９１３", "驗證碼 482913", "登入碼：482913", "登录码(482913)", "登录码【482913】",
            "密碼 abc12345", "パスワード: hunter2x", "비밀번호 1234", "contraseña: abc12345", "senha 482913", "пароль qwerty12",
            "認証コード 482913", "인증번호 482913", "인증 코드: 482913",
            "código de verificación: 482913", "Código de verificação 482913",
            "Код подтверждения: 482913", "Kode verifikasi 482913", "رمز التحقق 482913", "کد تایید ۴۸۲۹۱۳",
        ).forEach { assertTrue(it, auth(it)) }
    }

    @Test fun aBareEnglishCodeIsCaughtUnlessTheWordBeforeSaysOtherwise() {
        listOf(
            "Login code: 482913", "Your code is 482913", "Your Example ID Code is: 482913", "sign-in code 482913",
            "Your chat code: 482-913", "482913 is your login code", "482913 is your Example verification code",
            "code 482913", "Code: 4829", "code is 4829",
        ).forEach { assertTrue(it, auth(it)) }
        listOf(
            "zip code 10001", "Postal code: 100080", "error code 5001", "QR code 1234", "promo code 2024",
            "code review 2026", "barcode 12345678", "decode 12345", "10001 is your zip code",
            // 只隔着空格的 4 位数多半是年份
            "Advent of Code 2026", "Summer of Code 2026", "Code 2026 大会", "the code issue 12345",
        ).forEach { assertFalse(it, auth(it)) }
    }

    @Test fun codesThatAreNotCredentialsAndOrdinaryNumbersStay() {
        listOf(
            "取件码 482913", "兑换码 482913", "邀请码 482913", "扫二维码领 5000 积分", "邮编 100080", "页码 1024",
            "到账 3500 元", "订单 2026 年 11 月发货", "错误代码 5001", "电话号码 4829", "登录码已发送,5 分钟内有效",
            "确认码头的 2026 班次", "contraseña nueva enviada", "senha incorreta", "パスワード reset", "密碼已更新",
            // 密码这个词后面的句子里有个数字,不是密码
            "senha alterada em 12 de novembro", "contraseña cambiada el 12 de noviembre", "kata sandi diubah pada 12 November",
        ).forEach { assertFalse(it, auth(it)) }
    }

    // 网址、单号、电话照原样留着:用户以后要找的正是这些
    @Test fun briefKeepsLinksAndLongNumbers() {
        val text = "快递单号 SF1234567890,电话 138 1234 5678,详情 https://example.com/a"
        assertEquals(text, LearnText.brief(text))
    }

    @Test fun theWholeGateStillIncludesTheMainFilter() {
        assertTrue(LearnText.sensitive("验证码 482913"))
        assertTrue(LearnText.sensitive("登录码 482913"))
        assertFalse(LearnText.sensitive("取件码 482913"))
        assertFalse(LearnText.sensitive("周五 15:30 开会"))
    }
}
