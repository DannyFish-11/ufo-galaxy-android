package com.wangzan101.mika.settings.ui.models

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal sealed interface MediaTest {
    data object Idle : MediaTest
    data object Running : MediaTest
    data object Ok : MediaTest
    data class Failed(val reason: String) : MediaTest
}

/** 每个选择（含服务商、模型、协议）单独记录。切走再切回时，已有的付费请求可能仍在进行。 */
internal class MediaTrials<C : Any>(private val scope: CoroutineScope) {
    private val results = MutableStateFlow<Map<C, MediaTest>>(emptyMap())
    val states = results.asStateFlow()

    fun start(choice: C, generate: suspend () -> MediaTest) {
        // 在启动协程前占位，避免连续点击提交两次。
        results.update { current ->
            if (current[choice] == MediaTest.Running) return
            current + (choice to MediaTest.Running)
        }
        scope.launch {
            var result: MediaTest = MediaTest.Idle
            try {
                result = generate()
            } finally {
                results.update { it + (choice to result) }
            }
        }
    }
}
