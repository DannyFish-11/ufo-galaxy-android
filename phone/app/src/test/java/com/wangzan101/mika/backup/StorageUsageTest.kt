package com.wangzan101.mika.backup

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageUsageTest {
    @Test
    fun sumsEachItemAcrossItsDirsLargestFirstAndSkipsLinks() {
        val root = Files.createTempDirectory("storage").toFile()
        try {
            val runs = File(root, "runs/r1/screens").apply { mkdirs() }
            File(runs, "a.png").writeBytes(ByteArray(300))
            val externalRuns = File(root, "ext/runs").apply { mkdirs() }
            File(externalRuns, "b.png").writeBytes(ByteArray(200))
            val conv = File(root, "conversations").apply { mkdirs() }
            File(conv, "c.json").writeBytes(ByteArray(100))
            // 指向别处的链接不算进来
            Files.createSymbolicLink(File(conv, "link").toPath(), runs.toPath())

            val out = StorageUsage.measure(
                mapOf(
                    StorageItem.CONVERSATIONS to listOf(conv),
                    StorageItem.RUNS to listOf(File(root, "runs"), externalRuns),
                    StorageItem.CACHE to listOf(File(root, "missing")),
                ),
            )

            assertEquals(
                listOf(
                    StorageEntry(StorageItem.RUNS, 500),
                    StorageEntry(StorageItem.CONVERSATIONS, 100),
                    StorageEntry(StorageItem.CACHE, 0),
                ),
                out,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun anythingNotListedLandsInOtherSoTheTotalIsTheRealUsage() {
        val root = Files.createTempDirectory("storage").toFile()
        try {
            val conv = File(root, "files/conversations").apply { mkdirs() }
            File(conv, "c.json").writeBytes(ByteArray(100))
            // 没单列的目录(比如新加的功能):不在任何一项里,应进「其他」
            File(root, "files/new-feature").apply { mkdirs() }.let { File(it, "big.bin").writeBytes(ByteArray(700)) }

            val out = StorageUsage.measure(mapOf(StorageItem.CONVERSATIONS to listOf(conv)), roots = listOf(root))

            assertEquals(listOf(StorageEntry(StorageItem.OTHER, 700), StorageEntry(StorageItem.CONVERSATIONS, 100)), out)
            assertEquals(800L, out.sumOf { it.bytes })
        } finally {
            root.deleteRecursively()
        }
    }

    /** 页面只列有内容、看得懂的:缓存并进其他,正式版的详细 Trace 也并进去,0 字节不列,从大到小。 */
    @Test
    fun shownFoldsCacheAndReleaseTracesIntoOtherAndDropsEmptyRows() {
        val all = listOf(
            StorageEntry(StorageItem.SANDBOX, 900), StorageEntry(StorageItem.WEBVIEW, 40), StorageEntry(StorageItem.CACHE, 30),
            StorageEntry(StorageItem.OTHER, 20), StorageEntry(StorageItem.TRACES, 60), StorageEntry(StorageItem.CONVERSATIONS, 0),
        )
        assertEquals(
            listOf(StorageEntry(StorageItem.SANDBOX, 900), StorageEntry(StorageItem.OTHER, 110), StorageEntry(StorageItem.WEBVIEW, 40)),
            StorageUsage.shown(all, showTraces = false),
        )
        assertEquals(
            listOf(StorageEntry(StorageItem.SANDBOX, 900), StorageEntry(StorageItem.TRACES, 60), StorageEntry(StorageItem.OTHER, 50), StorageEntry(StorageItem.WEBVIEW, 40)),
            StorageUsage.shown(all, showTraces = true),
        )
    }
}
