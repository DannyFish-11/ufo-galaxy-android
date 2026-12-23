package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置子页的上一层:顶栏返回按钮和系统返回键共用 [parent] 这一张表。
 * 以前两处各写一套,插件、清单和工作流在返回时跳过了上一层,直接回到设置首页。
 */
class SettingsNavigationTest {
    /** 从别处直接打开的页(侧栏的常用任务、修复里的手机操作):返回回到原处,不先退到设置首页;往里点的下一层照常一层层回。 */
    @Test
    fun aPageOpenedDirectlyReturnsToWhereItWasOpenedFrom() {
        for (page in listOf(SettingsPage.Recommendations, SettingsPage.PhoneOps)) {
            assertEquals("$page 直接打开时返回离开设置", null, page.backTo(page))
            assertEquals("$page 从设置首页进来时回首页", SettingsPage.Home, page.backTo(null))
        }
    }

    /** 设置里跨分支跳过去的页(手机操作 › root → 高级 › root),返回回到跳出的那页,不退到 parent 那一支。 */
    @Test
    fun aPageJumpedToReturnsToWhereTheJumpStarted() {
        val jump = SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)
        assertEquals(SettingsPage.PhoneOps, SettingsPage.Root.backTo(null, jump))
        assertEquals(SettingsPage.Advanced, SettingsPage.Root.backTo(null))
        // 功能页缺权限的提示跳到权限页,返回回到功能页
        assertEquals(SettingsPage.Proactive, SettingsPage.Permissions.backTo(null, SettingsJump(SettingsPage.Proactive, SettingsPage.Permissions)))
    }

    @Test
    fun subPagesReturnToThePageTheyCameFrom() {
        assertEquals(SettingsPage.Home, SettingsPage.Home.parent())

        for (page in listOf(
            SettingsPage.Advanced, SettingsPage.PhoneOps,
            SettingsPage.MessagingChannels, SettingsPage.Capsule,
            SettingsPage.Language, SettingsPage.Recommendations,
            SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.Permissions,
        )) assertEquals("$page 应返回设置首页", SettingsPage.Home, page.parent())

        for (page in listOf(
            SettingsPage.Wechat, SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack,
        )) assertEquals("$page 应返回消息渠道", SettingsPage.MessagingChannels, page.parent())

        assertEquals(SettingsPage.PhoneOps, SettingsPage.AppPace.parent())
        assertEquals(SettingsPage.Capsule, SettingsPage.CapsuleEntries.parent())

        for (page in listOf(
            SettingsPage.Sandbox, SettingsPage.Plugins,
            SettingsPage.Root, SettingsPage.Developer,
        )) assertEquals("$page 应返回高级", SettingsPage.Advanced, page.parent())
        // 连接电脑(远程)、MCP 服务器(能力)都在设置首页上,返回设置首页
        assertEquals(SettingsPage.PhoneOps, SettingsPage.SelfCheck.parent())
        assertEquals(SettingsPage.Home, SettingsPage.ComputerAccess.parent())
        assertEquals(SettingsPage.Home, SettingsPage.McpServers.parent())

        // 用户平时会找的放回各自的页:网页搜索在首页,文件夹和应用访问在手机操作,环境变量在插件
        assertEquals(SettingsPage.Home, SettingsPage.WebSearch.parent())
        assertEquals(SettingsPage.PhoneOps, SettingsPage.DeviceDirectories.parent())
        assertEquals(SettingsPage.PhoneOps, SettingsPage.AppAccess.parent())
        assertEquals(SettingsPage.Plugins, SettingsPage.EnvVars.parent())
        assertEquals(SettingsPage.Developer, SettingsPage.RunStats.parent())
    }

    /** 每一页都能顺着上一层回到设置首页,没有环,也不会卡在中间。 */
    @Test
    fun everyPageReachesHomeWithoutCycles() {
        for (page in SettingsPage.entries) {
            var current = page
            val seen = mutableSetOf<SettingsPage>()
            while (current != SettingsPage.Home) {
                assertTrue("$page 的返回链有环:$seen", seen.add(current))
                current = current.parent()
            }
        }
    }
}
