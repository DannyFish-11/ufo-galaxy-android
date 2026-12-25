package com.wangzan101.mika.crossdevice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.crossdevice.CenterQuestions
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField

/** 电脑上的智能体在等人答:要批准的逐个列出来选,没有选项的写一句。点外面是先不答,通知还在。 */
@Composable
fun CenterQuestionDialog(questions: CenterQuestions) {
    val asking by questions.asking.collectAsState()
    val ask = asking.firstOrNull() ?: return
    var text by rememberSaveable(ask.decisionId) { mutableStateOf("") }
    LaunchedEffect(ask.decisionId) { questions.expire(ask.decisionId) }
    MikaDialog(
        onDismissRequest = { questions.later(ask.decisionId) },
        modifier = Modifier.testTag("center-question"),
        title = { Text(ask.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (ask.summary.isNotBlank()) Text(ask.summary)
                if (ask.options.isEmpty()) MikaTextField(text, { text = it }, Modifier.fillMaxWidth())
            }
        },
        actions = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ask.options.forEach { option ->
                    MikaButton(option.label, { questions.answer(ask.decisionId, option.id, null) },
                        Modifier.fillMaxWidth().testTag("center-question-${option.id}"), kind = ButtonKind.Secondary)
                }
                if (ask.options.isEmpty()) MikaButton(stringResource(R.string.cross_device_answer),
                    { questions.answer(ask.decisionId, null, text) }, Modifier.fillMaxWidth(), enabled = text.isNotBlank())
            }
        },
    )
}
