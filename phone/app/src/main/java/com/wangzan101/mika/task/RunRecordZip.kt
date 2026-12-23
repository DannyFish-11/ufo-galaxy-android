package com.wangzan101.mika.task

import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.core.remote.RunExportRecord
import com.wangzan101.mika.core.remote.RunRecordExport
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSummary
import com.wangzan101.mika.record.RunRecordStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 「查看过程」里的「导出本次记录」:先用 [RunRecordStore.copyTo] 取一份快照(任务还在跑也不读到写了一半的目录),
 * 再按电脑拉取运行记录那一套([RunRecordExport])脱敏,和 Mika 自己的日志、崩溃记录(按诊断信息那一套脱敏)一起打成 zip。
 * 不带截图。
 */
object RunRecordZip {
    const val RECORD = "run.jsonl"

    /**
     * 写进 [out]。[staging] 是临时目录,用完删掉;[logs] 是要一起带上的日志文件、[crashes] 是崩溃记录,
     * 在 zip 里分别放在 logs/、crash/ 下。记录不在了抛 [IOException]。
     */
    fun write(store: RunRecordStore, runId: String, staging: File, out: OutputStream, logs: List<File> = emptyList(), crashes: List<File> = emptyList()) {
        staging.deleteRecursively()
        try {
            if (!store.copyTo(runId, staging)) throw IOException("Run is unavailable")
            val summary = runCatching {
                RunEvent.json.decodeFromString(RunSummary.serializer(), File(staging, RunRecordStore.RUN_JSON).readText())
            }.getOrNull()
            val eventsFile = File(staging, RunRecordStore.EVENTS)
            val events = if (eventsFile.isFile) eventsFile.readLines().filter { it.isNotBlank() }
                .mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() } else emptyList()
            val payload = RunRecordExport.of(RunExportRecord(null, null, summary?.let { runId }, summary, events))
            ZipOutputStream(out).use { zip ->
                zip.text(RECORD, payload.jsonl)
                logs.filter { it.isFile }.forEach { zip.text("logs/${it.name}", Diagnostics.sanitize(it.readText())) }
                crashes.filter { it.isFile }.forEach { zip.text("crash/${it.name}", Diagnostics.sanitize(it.readText())) }
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun ZipOutputStream.text(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
