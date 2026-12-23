package com.wangzan101.mika.task

import com.wangzan101.mika.core.safety.guard.GuardCode
import com.wangzan101.mika.core.agent.ChainLink
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.FailureCode
import com.wangzan101.mika.core.agent.FailureTexts
import com.wangzan101.mika.core.agent.GuardWhy
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.i18n.ResFileTexts
import com.wangzan101.mika.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TaskFailureCopyTest {
    private val folders = listOf(
        "values" to "en", "values-zh" to "zh", "values-b+zh+Hant" to "zh-Hant", "values-ja" to "ja", "values-ko" to "ko",
        "values-es" to "es", "values-pt" to "pt", "values-ru" to "ru", "values-ar" to "ar", "values-fa" to "fa",
        "values-tr" to "tr", "values-in" to "in", "values-vi" to "vi",
    )

    /** 每种失败码(含有无原话、有无模型名的各个分支)的样本;参数里放可辨认的原话,检查它确实进了文案。 */
    private val samples: List<Pair<FailureCode, List<String>>> = listOf(
        FailureCode.StepLimit(37) to listOf("37"),
        FailureCode.CloseoutNoResult to emptyList(),
        FailureCode.NoNewData(4) to listOf("4"),
        FailureCode.NoAnswer to emptyList(),
        FailureCode.ToolCallAsText to emptyList(),
        FailureCode.ModelException("BoomX") to listOf("BoomX"),
        FailureCode.ModelAuth to emptyList(),
        FailureCode.IllegalHeader to emptyList(),
        FailureCode.QuotaExceeded to emptyList(),
        FailureCode.ProactiveBudget to emptyList(),
        FailureCode.ModelNotFound("", "") to emptyList(),
        FailureCode.ModelNotFound("modelQ", "") to listOf("modelQ"),
        FailureCode.ModelNotFound("", "saidW") to listOf("saidW"),
        FailureCode.ModelNotFound("modelQ", "saidW") to listOf("modelQ", "saidW"),
        FailureCode.ModelNotAvailable("modelQ") to listOf("modelQ"),
        FailureCode.ModelNotAvailable("") to emptyList(),
        FailureCode.ToolsUnsupported("modelQ") to listOf("modelQ"),
        FailureCode.ContextTooLong to emptyList(),
        FailureCode.ContentRefused to emptyList(),
        FailureCode.ReasoningEffortRejected("saidW") to listOf("saidW"),
        FailureCode.ServiceTierRejected("") to emptyList(),
        FailureCode.ServiceTierRejected("saidW") to listOf("saidW"),
        FailureCode.ModelRateLimited to emptyList(),
        FailureCode.Network to emptyList(),
        FailureCode.ProxyUnreachable to emptyList(),
        FailureCode.ProxyAuthFailed to emptyList(),
        FailureCode.Server(503, null) to listOf("503"),
        FailureCode.Server(400, "saidW") to listOf("400", "saidW"),
        FailureCode.StreamCut to emptyList(),
        FailureCode.BadResponse("", inStream = true) to emptyList(),
        FailureCode.BadResponse("saidW", inStream = false) to listOf("saidW"),
        FailureCode.ChatGptLimitReached to emptyList(),
        FailureCode.ChatGptNotEligible("") to emptyList(),
        FailureCode.ChatGptNotEligible("saidW") to listOf("saidW"),
        FailureCode.SignInExpired("AcctX") to listOf("AcctX"),
        FailureCode.AccountPlanNotAllowed("AcctX", "") to listOf("AcctX"),
        FailureCode.AccountPlanNotAllowed("AcctX", "saidW") to listOf("AcctX", "saidW"),
        FailureCode.ChainFailed(FailureCode.StepLimit(37), listOf(ChainLink("mainM", " HTTP 429", "x"), ChainLink("backB", " network", "y")))
            to listOf("37", "mainM", "HTTP 429", "backB", "network"),
        FailureCode.GroupUnavailable("grpG", "") to listOf("grpG"),
        FailureCode.GroupUnavailable("grpG", "saidW") to listOf("grpG", "saidW"),
        FailureCode.GroupExhausted("grpG", "") to listOf("grpG"),
        FailureCode.GroupExhausted("grpG", "saidW") to listOf("grpG", "saidW"),
        FailureCode.Cancelled to emptyList(),
        FailureCode.Aborted to emptyList(),
    ) + GuardWhy.entries.map { FailureCode.GuardStop(GuardCode.SandboxLoop, it) to listOf("sandbox_loop") }

    @Test fun everyFailureCodeHasTextWithItsArgumentsInEveryLanguage() {
        val previous = UiText.source
        try {
            folders.forEach { (folder, tag) ->
                UiText.source = ResFileTexts(folder, Locale.forLanguageTag(tag))
                samples.forEach { (code, args) ->
                    val text = failureText(code)
                    assertTrue("$folder $code", text.isNotBlank())
                    assertFalse("$folder $code: $text", Regex("""%\d*\$?[sd]""").containsMatchIn(text))
                    // 数字按语言写(阿拉伯语、波斯语用本地数字),和 %d 一样按该语言格式化后再比
                    args.map { a -> a.toLongOrNull()?.let { String.format(Locale.forLanguageTag(tag), "%d", it) } ?: a }
                        .forEach { assertTrue("$folder $code lacks $it: $text", text.contains(it)) }
                }
            }
        } finally {
            UiText.source = previous
        }
    }

    @Test fun codedFailuresFollowTheSelectedLanguage() {
        val previous = UiText.source
        try {
            val failure = FailureTexts.failed(FailureCode.ModelRateLimited, FailKind.Model)
            UiText.source = ResFileTexts("values-ar", Locale.forLanguageTag("ar"))
            val arabic = localizeTaskFailure(failure) as TaskState.Failed
            assertTrue(arabic.reason.contains("خدمة النموذج"))
            assertEquals(FailKind.Model, arabic.kind)
            assertEquals(FailureCode.ModelRateLimited, arabic.code)
            UiText.source = ResFileTexts.english
            val step = localizeTaskFailure(FailureTexts.failed(FailureCode.StepLimit(12), FailKind.StepLimit)) as TaskState.Failed
            assertEquals("Reached the 12-step limit; the task is not finished.", step.reason)
        } finally {
            UiText.source = previous
        }
    }

    @Test fun unstructuredFailuresAndSuccessfulAnswersRemainUntouched() {
        val failure = TaskState.Failed("旧记录里存的原因", FailKind.GaveUp)
        val success = TaskState.Succeeded("answer")
        assertSame(failure, localizeTaskFailure(failure))
        assertSame(success, localizeTaskFailure(success))
    }
}
