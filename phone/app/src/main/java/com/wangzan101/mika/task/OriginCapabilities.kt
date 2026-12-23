package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance

/**
 * 任务来源 → 能拿到哪些能力,只在这一处定义。[RunToolStage] 装工具时查这张表,
 * 再叠加和来源无关的本次条件(条件检查、只读、功能开关、用户原话)。
 * 机主自己的任务([RunProvenance.ownerTask]:手机上、机主私聊渠道里、定时计划起的)能力和手机上一样,
 * 只有看/操作 Mika 自己的界面留给手机上的任务;群聊、电脑(MCP)、子任务照旧收着。
 *
 * | 来源        | 不管自主照问 | 子代理 | 自身端口 | 设备文件 | 建定时 | 管定时 | 通知原文 | 推机主渠道 | 图片音视频 |
 * |-------------|------------|-------|---------|---------|-------|-------|---------|-----------|-----------|
 * | Ui          |            | ✓     | ✓       | ✓       | ✓     | ✓     | ✓       | ✓         | ✓         |
 * | Channel 私聊 |            | ✓     |         | ✓       | ✓     | ✓     | ✓       | ✓         | ✓         |
 * | Trigger     |            | ✓     |         | ✓       |       |       | ✓       | ✓         | ✓         |
 * | Channel 群聊 |            |       |         |         | ✓     | ✓     |         |           |           |
 * | Mcp         | ✓          | ✓     |         |         |       |       |         |           |           |
 * | Child       |            |       |         |         |       |       |         |           |           |
 */
data class OriginCapabilities(
    /** spawn_agent 子代理。 */
    /** 不管「自主模式」开没开,付款、打电话、卸载清空照样先问(电脑交来的任务:别人能让 Mika 动手的入口)。 */
    val alwaysAsk: Boolean = false,
    val childAgents: Boolean = false,
    /** 看/操作 Mika 自己的界面。 */
    val selfPort: Boolean = false,
    /** 读设备文件、从设备文件和授权文件夹导入工作区(相册导入不看来源)。 */
    val deviceImports: Boolean = false,
    /** 建定时计划;渠道来源记下渠道,到点结果发回。 */
    val schedule: Boolean = false,
    /** 列出、暂停、删除定时计划。 */
    val scheduleAdmin: Boolean = false,
    /** 主动能力攒下的通知原文与归纳。 */
    val notices: Boolean = false,
    /** channel_send_owner:把结果推到机主的消息渠道(机主绑了渠道才真给)。 */
    val channelOwner: Boolean = false,
    /** 图片、声音、视频、转写(生成、保存到相册等),各自的功能开关打开时才真给。 */
    val media: Boolean = false,
) {
    companion object {
        fun of(run: RunProvenance): OriginCapabilities = when {
            run.ownerTask -> OriginCapabilities(childAgents = true, selfPort = run.origin == RunOrigin.Ui, deviceImports = true,
                schedule = run.origin != RunOrigin.Trigger, scheduleAdmin = run.origin != RunOrigin.Trigger,
                notices = true, channelOwner = true, media = true)
            run.origin == RunOrigin.Channel -> OriginCapabilities(schedule = true, scheduleAdmin = true)
            run.origin == RunOrigin.Mcp -> OriginCapabilities(alwaysAsk = true, childAgents = true)
            else -> OriginCapabilities()
        }
    }
}
