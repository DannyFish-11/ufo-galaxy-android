package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.cap.phone.OperatingPace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AppPaceScreenLogicTest {
    /** 只列装着的 App;进来时单独设置过的在上面一组;都按名字排;空名字用包名;搜索按名字或包名。 */
    @Test
    fun appPaceGroupsListsInstalledAppsSplitByPinned() {
        val installed = listOf(
            "com.z.alpha" to "Alpha",
            "com.a.zeta" to "zeta",
            "com.m.beta" to "Beta",
            "com.blank.label" to "   ",
        )
        val overrides = mapOf(
            "com.a.zeta" to OperatingPace.FAST,
            "com.m.beta" to OperatingPace.HUMAN,
            "com.uninstalled.app" to OperatingPace.STANDARD,
        )
        val pinned = setOf("com.a.zeta", "com.uninstalled.app")
        val (custom, others) = appPaceGroups(installed, overrides, pinned, "")
        assertEquals(listOf("zeta"), custom.map { it.label })
        assertEquals(OperatingPace.FAST, custom.single().pace)
        // beta 是进来后才改的,留在下面一组,档位照旧显示
        assertEquals(listOf("Alpha", "Beta", "com.blank.label"), others.map { it.label })
        assertEquals(listOf(null, OperatingPace.HUMAN, null), others.map { it.pace })

        val (c2, o2) = appPaceGroups(installed, overrides, pinned, "  .BETA ")
        assertTrue(c2.isEmpty())
        assertEquals(listOf("com.m.beta"), o2.map { it.packageName })
    }

    @Test
    fun appPaceSaverPersistsOffCallerThreadAndKeepsLatestAcrossCancellation() {
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "app-pace-saver-test") }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val callerThread = Thread.currentThread().name
            val persistThreads = mutableListOf<String>()
            val persisted = mutableListOf<Map<String, OperatingPace>>()
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val allDone = CountDownLatch(2)

            val saver = AppPaceSaver(
                persist = { snapshot ->
                    val count = synchronized(persisted) {
                        persistThreads.add(Thread.currentThread().name)
                        persisted.add(snapshot)
                        persisted.size
                    }
                    if (count == 1) {
                        firstStarted.countDown()
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                    }
                    allDone.countDown()
                },
                ioDispatcher = dispatcher,
            )

            val scope = CoroutineScope(Job())
            val first = mapOf("com.a" to OperatingPace.HUMAN)
            val stale = mapOf("com.a" to OperatingPace.STANDARD)
            val latest = mapOf("com.b" to OperatingPace.FAST)

            saver.enqueue(scope, first)
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
            saver.enqueue(scope, stale)
            saver.enqueue(scope, latest)
            scope.cancel()
            releaseFirst.countDown()

            assertTrue(allDone.await(5, TimeUnit.SECONDS))
            assertTrue(persistThreads.all { it != callerThread })
            assertEquals(listOf(first, latest), persisted)
        } finally {
            dispatcher.close()
        }
    }
}
