package com.wangzan101.mika.capsule

import com.wangzan101.mika.crossdevice.CrossDeviceState
import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.settings.TaskTemplate

/**
 * 点开胶囊后扇形里能放进固定四格的入口;[Saved] 是某一条常用任务、[MiniApp] 是某一个小应用(编号都在 [LaunchSlot.taskId])。
 * 只往后加:存下的写法按名字认,旧的写法照旧读得回。
 */
enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenMika, Saved, MiniApp;
    /** 这一格要带编号([LaunchSlot.taskId]):常用任务、小应用。 */
    val hasId: Boolean get() = this == Saved || this == MiniApp
}

/** 点了一条常用任务:[Send] 直接发出,[Fill] 先在卡片里填好待填的空再发。 */
enum class SavedAction { Send, Fill }

/**
 * 卡片里填一条常用任务的空,规则和对话页的 TaskFillDialog 一样:[fields] 是提示词里的待填项,最多
 * [TaskTemplate.MAX_FIELDS] 个([tooMany] 时一项都不让发);[values] 和 [fields] 一一对应。
 * 每一项都填了(只有空格不算)才有 [text],就是填好的提示词,不会带着 `{{…}}` 发出去;否则为 null,发送键点不了。
 */
data class SavedFill(val task: RecommendedTask, val values: List<String> = List(shownFields(task).size) { "" }) {
    val fields: List<String> get() = shownFields(task)
    val tooMany: Boolean get() = TaskTemplate.fields(task.prompt).size > TaskTemplate.MAX_FIELDS
    val text: String? get() = TaskTemplate.render(task.prompt, fields.zip(values).toMap())

    fun with(index: Int, value: String): SavedFill = copy(values = values.toMutableList().also { it[index] = value })
}

private fun shownFields(task: RecommendedTask) = TaskTemplate.fields(task.prompt).take(TaskTemplate.MAX_FIELDS)

/** 固定四格里的一格:[entry] 是 [LaunchEntry.Saved] 时 [taskId] 是那条常用任务的编号,是 [LaunchEntry.MiniApp] 时是小应用的编号,其余为 null。 */
data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)

/** 长按胶囊做什么:[Talk] 按住说话;[Ignore] 什么都不做(关了「长按胶囊直接说话」);[Tap] 照旧当成点了一下(本来就说不了话时)。 */
enum class CapsuleLongPress { Talk, Ignore, Tap }

/** 扇形里的一个按钮,从上到下:状态入口(有事时才有)、还没看的结果、固定四格、跨设备、隐藏。 */
sealed interface ArcItem {
    /** 胶囊此刻说的那件事:[title] 是那件事的标题,[count] 只在 [CapsuleKind.Notice] 时有(还没看的提醒条数)。文字见 [CapsuleLauncher.statusLabel]。 */
    data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem

    /**
     * 办完了、还没看过的那件(见 [CapsuleModel.unseen]):胶囊已经回到别的样子(空闲、在跑新的一件)也还在,
     * 点了打开 [conversationId] 那个对话的卡片。[kind] 是办好了 / 没办成 / 停了,字和图标同状态入口的「看结果」。
     */
    data class Result(val kind: CapsuleKind, val title: String?, val conversationId: String) : ArcItem {
        val status: Status get() = Status(kind, title)
    }

    /** 固定四格里的一格;[label] 是按钮旁给人看的字(常用任务用它的标题)。 */
    data class Slot(val slot: LaunchSlot, val label: String) : ArcItem

    /** 是不是「问这一屏」这一格:只有这一格长按才进区域截图,别的入口没有。 */
    fun isAskScreen(): Boolean = this is Slot && slot.entry == LaunchEntry.AskScreen

    /** 跨设备的开关:没配过对时点了去配对,配过就是开和关。不能换、不能删。 */
    data class CrossDevice(val state: CrossDeviceState) : ArcItem

    /** 收起胶囊。不能换、不能删。 */
    data object Hide : ArcItem
}

/**
 * 扇形入口的纯逻辑:固定四格怎么存、此刻拼出哪些按钮、固定四格发给哪个对话。不读盘。
 */
object CapsuleLauncher {
    /** 没设过、读不出时的四格:问这一屏、说话、打字、常用任务。 */
    val DEFAULT: List<LaunchSlot> = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }

    private const val SLOTS = 4

    /** 读回存下的四格(格式见 [format]);读不出、不是四个、有重复时整份回 [DEFAULT],不拼半份。 */
    fun parse(raw: String?): List<LaunchSlot> {
        val slots = raw?.split(',')?.map { slot(it) ?: return DEFAULT } ?: return DEFAULT
        return if (slots.size == SLOTS && slots.distinct().size == SLOTS) slots else DEFAULT
    }

    /** 存成 `AskScreen,Talk,Type,Saved:<编号>`;小应用那格是 `MiniApp:<编号>`。 */
    fun format(slots: List<LaunchSlot>): String =
        slots.joinToString(",") { if (it.entry.hasId) "${it.entry.name}:${it.taskId}" else it.entry.name }

    private fun slot(token: String): LaunchSlot? {
        val name = token.substringBefore(':')
        val id = token.substringAfter(':', missingDelimiterValue = "")
        val entry = LaunchEntry.entries.firstOrNull { it.name == name } ?: return null
        return when {
            entry.hasId -> if (id.isBlank()) null else LaunchSlot(entry, id)
            ':' in token -> null
            else -> LaunchSlot(entry)
        }
    }

    /**
     * 读屏念的「点一下胶囊做什么」:胶囊上闪着一句、点它打开 Mika 时是打开 Mika;出扇形的样子([opensArc])是展开入口;
     * 急事、交到你手上时照旧是展开看这件事。
     */
    fun tapLabel(kind: CapsuleKind, noteOpensMika: Boolean): String = when {
        noteOpensMika -> tr(R.string.capsule_voice_open)
        opensArc(kind) -> tr(R.string.capsule_arc_open_shortcuts)
        else -> tr(R.string.capsule_expand)
    }

    /** 点胶囊出不出扇形:有急事、App 已交到你手上时照旧直接展开卡片。 */
    fun opensArc(kind: CapsuleKind): Boolean = !kind.needsYou && kind != CapsuleKind.HandedOver

    /**
     * 此刻扇形里的按钮:状态入口([CapsuleKind.Idle] 时没有;[CapsuleKind.Notice] 时带上还没看的条数)+ 还没看的结果([unseen],
     * 胶囊此刻说的就是那件时不重复)+ 四格([resolve]) + 跨设备 + 隐藏。
     * [canTalk] 为 false(没开语音)时「说话」去掉。
     * [miniApps] 是此刻有的小应用(编号 → 名字);为 null 表示还没读到,小应用那格照留,用「小应用」兜底。
     */
    fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean,
              miniApps: Map<String, String>? = null, unseen: List<CardRun> = emptyList(), crossDevice: CrossDeviceState? = null): List<ArcItem> {
        val status = if (view.kind == CapsuleKind.Idle) null
        else ArcItem.Status(view.kind, statusTitle, if (view.kind == CapsuleKind.Notice) view.count else 0)
        val results = unseen.filter { it.run.key != view.runKey }
            .map { ArcItem.Result(it.kind, oneLineTitle(it.run.goal), it.run.conversationId) }
        val four = resolve(slots, saved, canTalk, miniApps).mapNotNull { slot ->
            when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.let { ArcItem.Slot(slot, it.title) }
                LaunchEntry.MiniApp -> ArcItem.Slot(slot, miniApps?.get(slot.taskId)?.takeIf { it.isNotBlank() } ?: label(slot.entry))
                else -> ArcItem.Slot(slot, label(slot.entry))
            }
        }.filter { canTalk || it.slot.entry != LaunchEntry.Talk }
        return listOfNotNull(status) + results + four + listOfNotNull(crossDevice?.let(ArcItem::CrossDevice)) + ArcItem.Hide
    }

    /** 任务目标压成一行当入口上的标题;空白为 null。 */
    fun oneLineTitle(goal: String): String? = goal.replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }

    /**
     * 四格此刻实际是什么(和 [slots] 一样长):换进来的常用任务已经删了的那格,换成第一个还不在四格里的默认入口([DEFAULT]),
     * 默认的都在了再用其他入口([EXTRA]),不和别格撞、不少一格;[canTalk] 为 false 时不换成用不了的「说话」。
     * 设置页那一行写明换成了什么,也按这个算。小应用那格同理:[miniApps] 读到了(不为 null)而里面没有它时算删了;
     * 还没读到时不动它。
     */
    fun resolve(slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean, miniApps: Map<String, String>? = null): List<LaunchSlot> {
        fun gone(slot: LaunchSlot) = when (slot.entry) {
            LaunchEntry.Saved -> saved.none { it.id == slot.taskId }
            LaunchEntry.MiniApp -> miniApps != null && slot.taskId !in miniApps
            else -> false
        }
        val taken = slots.filterNot(::gone).toMutableSet()
        return slots.map { slot ->
            if (!gone(slot)) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    /**
     * 删了小应用 [appId] 时存下的四格:钉着它的那格换成 [resolve] 对删了的格子会换成的入口(还不在四格里的默认入口,再用其他入口);
     * 别的格子不动,没钉着时原样返回。
     */
    fun unpin(slots: List<LaunchSlot>, appId: String, canTalk: Boolean): List<LaunchSlot> {
        val mine = LaunchSlot(LaunchEntry.MiniApp, appId)
        if (mine !in slots) return slots
        val taken = slots.filter { it != mine }.toMutableSet()
        return slots.map { slot ->
            if (slot != mine) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    /** 状态入口旁的字:看进度、看结果(带办好了 / 没办成 / 停了)、看后台网页、看提醒几条。拿不到任务名(空白)时不带那一段。 */
    fun statusLabel(item: ArcItem.Status): String {
        val title = item.title?.takeIf { it.isNotBlank() }
        fun progress() = if (title == null) tr(R.string.capsule_arc_progress_untitled) else tr(R.string.capsule_arc_progress, title)
        fun result(@StringRes state: Int) = if (title == null) tr(R.string.capsule_arc_result_untitled, tr(state))
            else tr(R.string.capsule_arc_result, title, tr(state))
        return when (item.kind) {
            CapsuleKind.Running, CapsuleKind.Held -> progress()
            CapsuleKind.Done -> result(R.string.capsule_done)
            CapsuleKind.Failed -> result(R.string.capsule_failed)
            CapsuleKind.Cancelled -> result(R.string.capsule_stopped)
            CapsuleKind.KeptPage -> tr(R.string.capsule_arc_kept_page)
            CapsuleKind.Notice -> trPlural(R.plurals.capsule_arc_notices, item.count)
            // 急事、交到你手上时不出扇形([opensArc]),空闲时没有状态入口([items]):走不到这里,按看进度说
            CapsuleKind.HandedOver, CapsuleKind.NeedTakeover, CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer,
            CapsuleKind.NeedStep, CapsuleKind.Idle -> progress()
        }
    }

    /** 扇形开着时胶囊变成了点它要直接展开卡片的样子(急事、交到你手上):扇形收起,不盖住那件事。 */
    fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)

    /** 固定四格发给哪个对话:有任务还没结束时开新对话,不插进那件事;否则是空闲卡片接着的那个([idle])。 */
    fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat = busyTarget(runs) ?: idle

    /** 不用读盘就知道发给谁:有任务还没结束时就是新对话(见 [target]);否则为 null,得先读空闲卡片接着的那个。 */
    fun busyTarget(runs: List<CardRun>): CardView.Chat? =
        if (runs.any { it.kind.active }) CardView.Chat(null, fresh = true) else null

    /** 点了入口、等完读盘时这一下还算不算:胶囊没了([kind] 为 null)、变成了急事或交到你手上(不出扇形的样子)就不算了。 */
    fun keepsLaunch(kind: CapsuleKind?): Boolean = kind != null && opensArc(kind)

    /** 一条常用任务点了怎么办:标了要填([RecommendedTask.fillIn])、提示词里也真有待填的空才先填,否则直接发(和对话页挑法一样)。 */
    fun savedAction(task: RecommendedTask): SavedAction =
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) SavedAction.Fill else SavedAction.Send

    /** 能换进固定四格、又不在默认四个里的入口(常用任务另算,见 [candidates])。 */
    private val EXTRA = listOf(LaunchEntry.NewChat, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenMika).map { LaunchSlot(it) }

    /**
     * 设置里点了一格时能换成什么:新对话、语音通话、教 Mika、打开 Mika、每条常用任务([saved])、默认四个里此刻不在四格的。
     * 已在四格里的(包括点的这一格自己)不列,换上去不会和别格撞。
     */
    fun candidates(slots: List<LaunchSlot>, saved: List<RecommendedTask>): List<LaunchSlot> =
        (EXTRA + saved.map { LaunchSlot(LaunchEntry.Saved, it.id) } + DEFAULT).filter { it !in slots }.distinct()

    /** 第 [index] 格换成 [slot]。[slot] 已在别格、[index] 不在四格里时原样返回:存下的总是四个不重复的(否则 [parse] 会整份回默认)。 */
    fun replace(slots: List<LaunchSlot>, index: Int, slot: LaunchSlot): List<LaunchSlot> {
        if (index !in slots.indices || slots.withIndex().any { (i, s) -> i != index && s == slot }) return slots
        return slots.toMutableList().also { it[index] = slot }
    }

    /** 一格在设置列表里的编号(拖动排序用),和存下的写法一样,例如 `Type`、`Saved:<编号>`、`MiniApp:<编号>`;四格不重复,编号也不重复。 */
    fun key(slot: LaunchSlot): String = format(listOf(slot))

    /** 按拖完的顺序 [keys](见 [key])重排四格;[keys] 不是这四格的一种排法时原样返回。 */
    fun reorder(slots: List<LaunchSlot>, keys: List<String>): List<LaunchSlot> {
        val byKey = slots.associateBy(::key)
        if (keys.size != slots.size || keys.toSet() != byKey.keys) return slots
        return keys.map(byKey::getValue)
    }

    /** 长按胶囊做什么:说不了话([canTalk] 为 false)时照旧是点按;能说话时看「长按胶囊直接说话」开没开([holdToTalk]),关了什么都不做。 */
    fun longPress(canTalk: Boolean, holdToTalk: Boolean): CapsuleLongPress = when {
        !canTalk -> CapsuleLongPress.Tap
        holdToTalk -> CapsuleLongPress.Talk
        else -> CapsuleLongPress.Ignore
    }

    /** 固定四格里一个入口的名字(设置页、扇形共用);[LaunchEntry.Saved] 要用那条常用任务的标题,这里只给个兜底。 */
    fun label(entry: LaunchEntry): String = when (entry) {
        LaunchEntry.AskScreen -> tr(R.string.capsule_arc_ask_screen)
        LaunchEntry.Talk -> tr(R.string.capsule_arc_talk)
        LaunchEntry.Type -> tr(R.string.capsule_arc_type)
        LaunchEntry.Favorites -> tr(R.string.recommendations_title)
        LaunchEntry.NewChat -> tr(R.string.capsule_arc_new_chat)
        LaunchEntry.VoiceCall -> tr(R.string.capsule_arc_voice_call)
        LaunchEntry.Teach -> tr(R.string.capsule_arc_teach)
        LaunchEntry.OpenMika -> tr(R.string.capsule_arc_open_mika)
        // 常用任务那格用任务标题,见 [items];走到这里说明调用方没带标题
        LaunchEntry.Saved -> tr(R.string.recommendations_title)
        // 小应用那格用它的名字,见 [items];名字还没读到时用这个
        LaunchEntry.MiniApp -> tr(R.string.miniapp_flag_title)
    }
}
