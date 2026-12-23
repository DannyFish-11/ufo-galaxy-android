package com.wangzan101.mika.memory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.wangzan101.mika.core.learn.memory.MemoryStatus
import com.wangzan101.mika.memory.MemoryRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 设置首页「记忆」「技能」两行行尾的数:记了几条(关于你、偏好、做法),有几个技能。 */
data class MemorySummary(val memories: Int, val skills: Int)

/** 进页面时(和 [refresh] 变了时)在后台读一次;读出之前是 null。 */
@Composable
fun rememberMemorySummary(runtime: MemoryRuntime, refresh: Any? = null): State<MemorySummary?> = produceState<MemorySummary?>(null, runtime, refresh) {
    value = withContext(Dispatchers.IO) { runCatching { runtime.summary() }.getOrNull() }
}

private fun MemoryRuntime.summary(): MemorySummary {
    val items = store().items.value
    return MemorySummary(
        memories = items.count { it.status == MemoryStatus.active },
        skills = skills().list().size,
    )
}
