package com.wangzan101.mika.cap.phone.a11y

import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.cap.phone.display.AgentDisplay
import com.wangzan101.mika.core.cap.phone.SplashAd
import com.wangzan101.mika.core.cap.phone.SplashAdSkipper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机:在 Mika 的屏上冷启动几个常带开屏广告的 App,打开之后跑 [SplashAdSkipper],看点没点掉、点完还在不在广告页。
 * 广告不是每次都出,所以只要求出了广告的那几个都点掉了。要测的 App 没装就跳过。
 */
@RunWith(AndroidJUnit4::class)
class SplashAdDeviceTest {
    private val apps = (InstrumentationRegistry.getArguments().getString("apps") ?: "com.moji.mjweather,com.baidu.searchbox,com.cubic.autohome")
        .split(',').filter(String::isNotBlank)

    private val agent = run {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val m = android.util.DisplayMetrics().also {
            @Suppress("DEPRECATION")
            ctx.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val shell = DeviceSupport.shell()
        val d = AgentDisplay(shell, m.widthPixels, m.heightPixels, m.densityDpi, ctx.getSystemService(android.hardware.display.DisplayManager::class.java))
        DeviceSupport.Agent(d, AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d)))
    }

    @After fun tearDown() = agent.release()

    @Test fun splashAdsAreSkippedRightAfterLaunch() = runBlocking {
        val installed = apps.filter { DeviceSupport.sh("pm path $it").isNotBlank() }
        assumeTrue("none of $apps installed", installed.isNotEmpty())
        val stuck = mutableListOf<String>()
        for (pkg in installed) {
            DeviceSupport.sh("am force-stop $pkg")
            val t0 = System.currentTimeMillis()
            val opened = agent.screen.openApp(pkg, cold = true)
            val t1 = System.currentTimeMillis()
            val taps = SplashAdSkipper.run(agent.screen, pkg) { println("SplashPoll $pkg $it") }.tapped
            val t2 = System.currentTimeMillis()
            // 交出屏幕之后的后台监视,和打开工具里一样;盯完再看一秒,还停在带「跳过」的页面上就是没点掉
            val late = mutableListOf<String>()
            SplashAdSkipper.watch(this, agent.screen, pkg) { late += "$it at ${System.currentTimeMillis() - t1}" }.join()
            println("SplashWatch $pkg late=$late")
            var left: com.wangzan101.mika.core.screen.uistate.SkipNode? = null
            repeat(2) { kotlinx.coroutines.delay(500); left = left ?: agent.screen.skipScan()?.let { SplashAd.pick(it, pkg) } }
            val after = agent.screen.peek()
            println("SplashAd $pkg opened=$opened openMs=${t1 - t0} skipMs=${t2 - t1} taps=$taps " +
                "after: pkg=${after.packageName} elements=${after.elements.count { it.meaningful }} stillSkip=$left")
            if (left != null) stuck += "$pkg $left"
            DeviceSupport.sh("am force-stop $pkg")
        }
        assertTrue("still on a splash ad: $stuck", stuck.isEmpty())
    }

    /** 对比:整个打开步骤(打开、跳广告、等稳再读一屏给模型)有跳过和没跳过各要多久,最后那屏是不是还在广告上。手动跑,不做断言。 */
    @Test fun launchTimeWithAndWithoutSkip() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("abRounds") != null)
        val rounds = InstrumentationRegistry.getArguments().getString("abRounds")!!.toInt()
        for (pkg in apps.filter { DeviceSupport.sh("pm path $it").isNotBlank() }) repeat(rounds) { round ->
            for (skip in listOf(false, true)) {
                DeviceSupport.sh("am force-stop $pkg")
                kotlinx.coroutines.delay(500)
                val t0 = System.currentTimeMillis()
                agent.screen.openApp(pkg, cold = true)
                val r = if (skip) SplashAdSkipper.run(agent.screen, pkg) { println("SplashPoll $pkg $it") } else null
                val taps = r?.tapped?.size ?: 0
                agent.screen.waitStable(1_500)
                val s = agent.screen.snapshot()
                val ms = System.currentTimeMillis() - t0
                println("SplashAB $pkg round=$round skip=$skip ms=$ms taps=$taps adLeft=${agent.screen.skipScan()?.let { SplashAd.pick(it, pkg) } != null} elements=${s.elements.count { it.meaningful }}")
            }
            DeviceSupport.sh("am force-stop $pkg")
        }
    }
}
