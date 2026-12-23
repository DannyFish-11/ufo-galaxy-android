package com.wangzan101.mika.calls

import com.wangzan101.mika.i18n.ResFileTexts
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallFarewellPolicyTest {
    @Test fun recognizesCompleteDirectClosingsInNaturalSpeech() {
        listOf(
            "再见。", "拜拜！", "拜拜再见", "好谢谢拜拜", "谢谢您，再见！", "再见，谢谢！",
            "好的，那就先这样吧，再见。", "我这边没别的事了，回头再聊，拜拜。",
            "那我就先挂了啊", "我这边先挂电话了。", "你挂吧！", "可以挂了。",
            "麻烦您帮我挂断电话吧。", "麻烦挂一下电话。", "请挂断。", "可以结束这次通话了。",
        ).forEach { assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun seeYouAtAnAgreedTimeAndALoneGoodbyeCloseTheAssistantTurn() {
        listOf(
            "嗯嗯，好的。好呀，谢谢您，那周五见。", "好的，谢谢您，再见！", "那麻烦您了，再见！",
            "好的，那我们到时候见。", "谢谢，明天见。", "那我先挂了，晚点再联系您，再见。", "好，回头见啦",
            "謝謝您，那周五見。", "好的，星期六见",
            // 繁体的「週五」「週末」:同一个正则里别的繁体字形都认，这里的「週」原来漏了
            "謝謝您，那週五見。", "好的，那週末見。",
        ).forEach { assertTrue(it, CallFarewellPolicy.isAssistantClosing(it)) }
        listOf(
            "那我们明天见面聊？", "周五见可以吗？", "好的，周五晚上六点半。", "麻烦帮我订周五六点半。",
            "您可以说：再见。", "对方说，周五见。", "明天见面再说", "好的，谢谢。",
        ).forEach { assertFalse(it, CallFarewellPolicy.isAssistantClosing(it)) }
    }

    @Test fun ordinaryAcknowledgementsAndOpenEndedClosuresAreNotHangupConsent() {
        listOf("", "。", "好", "好的，谢谢。", "没问题", "我没别的事了。", "那就先这样吧。",
            "回头再聊", "拜", "挂了", "还行，辛苦了", "通话结束").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }

    @Test fun questionsNegationsAndQuotesDoNotTriggerHangup() {
        listOf(
            "我说再见了吗？", "现在可以挂断电话了吗", "可以挂了？", "你挂吧?", "可以挂了吧？",
            "不要挂断电话。", "先别挂。", "我还没说再见", "不是叫你挂断电话",
            "‘再见’", "他说再见", "我让他挂断电话", "他说：‘你挂吧’", "请把再见这个词记下来",
            "请问可以先挂了再打回来吗？再见", "没事，不用挂，再见",
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun traditionalChineseReportedOrSuggestedClosingsAreNotAssistantClosings() {
        // 转述别人的话、教对方怎么说,繁体写法和简体一样不算收尾
        val reported = listOf(
            "對方說，謝謝，我們先這樣吧。", "遇到推銷電話，您可以說：謝謝，我們就聊到這裡。",
            "舉例來說，謝謝您，那就先這樣。", "請跟對方說，我們先這樣吧。",
        )
        assertEquals(emptyList<String>(), reported.filter(CallFarewellPolicy::isAssistantClosing))
        listOf("謝謝，我們先這樣吧。", "謝謝，我們就聊到這裡。", "謝謝您，那就先這樣。").forEach {
            assertTrue(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun talkingUpToHereIsAClosingNotReportedSpeech() {
        // 「就说到这里」是收尾,不能被「就说」当成教对方怎么说;简繁都认
        listOf("那我们就说到这里吧。", "好，那就说到这里。", "那我們就說到這裡吧。", "謝謝，我們先說到這裡。").forEach {
            assertTrue(it, CallFarewellPolicy.isAssistantClosing(it))
        }
        listOf("您可以说：我们就说到这里。", "請跟對方說，我們就說到這裡。").forEach {
            assertFalse(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun aFarewellWithMoreBusinessStillLeavesTheCallOpen() {
        listOf(
            "再见，等一下我还有个问题", "我先挂了吧，不过再确认一遍", "好，改成三点，再见",
            "拜拜，顺便帮我问下时间", "刚才说再见是开玩笑", "那就这样吧，再见。别挂！",
            "再见".repeat(60),
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun recognizesMultilingualClosingsAndRejectsNegationsOrQuestions() {
        listOf(
            "Goodbye!", "Bye, thank you!", "Okay, thanks, bye bye.", "I'm hanging up now, bye!",
            "You can hang up now, thank you.", "That's all, see you later!",
            "Gracias, adiós.", "Au revoir, merci!", "Vielen Dank, auf Wiedersehen!",
            "Obrigado, tchau!", "Grazie, arrivederci!", "До свидания, спасибо!",
            "ありがとうございました。失礼いたします。", "감사합니다. 안녕히 계세요.",
            "धन्यवाद, अलविदा।", "شكرا، مع السلامة", "Terima kasih, sampai jumpa!",
            "Teşekkürler, hoşça kalın!", "Cảm ơn, tạm biệt!", "ขอบคุณครับ ลาก่อน",
        ).forEach { assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }

        listOf(
            "Goodbye?", "Can I hang up?", "Don't hang up!", "Wait, hold on, bye!",
            "Bye, one more question", "Okay, thank you.", "Sounds good.",
            "Ne raccroche pas!", "Nicht auflegen, bitte!", "रुको, फ़ोन मत काटो",
            "He said goodbye.", "\"Goodbye\"", "'Goodbye'",
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }

        assertTrue(CallFarewellPolicy.isAssistantClosing("Our time is almost up, let's wrap up here. Goodbye."))
        assertTrue(CallFarewellPolicy.isAssistantClosing("Have a great day!"))
        assertTrue(CallFarewellPolicy.isAssistantClosing("時間差不多了，那我們先這樣吧"))
        assertTrue(CallFarewellPolicy.isAssistantClosing("زمان ما تقریباً به پایان رسیده، همین‌جا تمام می‌کنیم. خداحافظ."))
        assertTrue(CallFarewellPolicy.isAssistantClosing("Bye~"))
        assertFalse(CallFarewellPolicy.isAssistantClosing("Could you say goodbye?"))
        assertFalse(CallFarewellPolicy.isExplicitCallerFarewell("x".repeat(5000)))
    }

    @Test fun spanishClosingsOpenedWithAnInvertedExclamationMarkAreRecognized() {
        val assistant = listOf("¡Adiós!", "Gracias por su tiempo. ¡Hasta luego!", "Gracias, ¡adiós!")
        val caller = listOf("¡Adiós!", "Gracias, ¡adiós!")
        assertEquals(
            emptyList<String>(),
            assistant.filterNot(CallFarewellPolicy::isAssistantClosing).map { "assistant: $it" } +
                caller.filterNot(CallFarewellPolicy::isExplicitCallerFarewell).map { "caller: $it" },
        )
        // 「¡」后面跟着道别,前面有「等一下」、问句或同一句里别的话时照旧不算
        listOf(
            "¡Espera, adiós!", "¿Ya puedo colgar? ¡Adiós!", "¡No cuelgues!",
            "En español se dice ¡adiós!", "Él dijo: ¡adiós!",
        ).forEach {
            assertFalse(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun everyLocalesTimeLimitClosingLineIsRecognized() {
        val folders = File("src/main/res").listFiles { f -> f.isDirectory && File(f, "strings_calls.xml").isFile }!!
            .map { it.name }.sorted()
        assertEquals(15, folders.size)
        folders.forEach { folder ->
            val line = ResFileTexts(folder, Locale.ROOT).strings.getValue("calls_closing_line")
            assertTrue("$folder: $line", CallFarewellPolicy.isAssistantClosing(line))
        }
        assertTrue(CallFarewellPolicy.isAssistantClosing("时间差不多了，那我们先这样吧"))
    }

    @Test fun uyghurFarewellsInBothScripts() {
        listOf("بولىدۇ، رەھمەت، خەير خوش", "ماقۇل، خەير خوش", "Bolidu, rehmet, xeyr xosh", "Maqul, tëlëfonni qoyuwëtey").forEach {
            assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
        listOf("توختاپ تۇر، خەير خوش", "تېلېفوننى قويۇۋەتمەڭ", "خەير خوش دېگەن نېمە؟", "بولىدۇ", "Xosh dëgen nëme?").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }

    @Test fun ambiguousForeignWordsAloneAreNotCallerFarewells() {
        // 打招呼也说的(buen día、ciao、пока、失礼します),光一个挂断动词(可能在问或转述),都不当成要挂
        listOf("Buen día", "Ciao!", "はい、失礼します", "Colgar", "Desligar", "Hang up", "Пока", "End the call",
            "خوش", "Xosh", "خوش آمدید", "Xosh kelibsiz").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
        listOf("I'll hang up now, bye.", "You can hang up now.", "Vale, voy a colgar.", "Obrigado, vou desligar.",
            "Puedes colgar.", "ありがとうございました。お先に失礼します。").forEach {
            assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }
}
