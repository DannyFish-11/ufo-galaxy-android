package com.wangzan101.mika.chat.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 气泡上方淡色引用块:单条无批注照旧,多条带批注逐条渲染。 */
@RunWith(AndroidJUnit4::class)
class SentQuoteTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun singleUnannotatedQuoteShowsItsText() {
        compose.setContent {
            MikaTheme {
                SentQuote(QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(QuoteMessage.AnnotatedQuote("上海今天晴"))), 240.dp)
            }
        }
        compose.onNodeWithTag("sent-quote").assertExists()
        compose.onNodeWithText("上海今天晴").assertExists()
    }

    @Test fun multipleQuotesWithNotesRenderEachBlock() {
        compose.setContent {
            MikaTheme {
                SentQuote(
                    QuoteMessage.Quotes(
                        QuoteMessage.From.Mika,
                        listOf(QuoteMessage.AnnotatedQuote("第一段", "批注一"), QuoteMessage.AnnotatedQuote("第二段")),
                    ),
                    240.dp,
                )
            }
        }
        compose.onNodeWithTag("sent-quote").assertExists()
        compose.onNodeWithText("第一段").assertExists()
        compose.onNodeWithText("批注一").assertExists()
        compose.onNodeWithText("第二段").assertExists()
    }
}
