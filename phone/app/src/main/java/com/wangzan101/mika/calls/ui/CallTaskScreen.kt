package com.wangzan101.mika.calls.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.R
import com.wangzan101.mika.calls.CallActionResult
import com.wangzan101.mika.calls.CallConfig
import com.wangzan101.mika.calls.CallPolicy
import com.wangzan101.mika.calls.CallRuntimeState
import com.wangzan101.mika.calls.CallSim
import com.wangzan101.mika.calls.CallTaskBrief
import com.wangzan101.mika.calls.templates.CallTemplate
import com.wangzan101.mika.calls.templates.CallTemplateStore
import com.wangzan101.mika.core.calls.PhoneCallScene
import com.wangzan101.mika.ui.components.*
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.memory.ui.Row

/** A private draft in the workspace, never a saved call profile or background request. */
@Stable
internal class CallTaskDraft {
    /** The number with its cursor/selection, so the dial pad edits where the user is pointing. */
    var numberInput by mutableStateOf(TextFieldValue())
    var number: String
        get() = numberInput.text
        set(value) { if (value != numberInput.text) numberInput = TextFieldValue(value, TextRange(value.length)) }
    var goal by mutableStateOf("")
    var questions by mutableStateOf("")
    var context by mutableStateOf("")
    var constraints by mutableStateOf("")
    /** 这通电话的类别([PhoneCallScene.id]),套用带类别的通话模板时带上;空 = 没有。 */
    var scene by mutableStateOf("")
    var simOverride by mutableStateOf<String?>(null)
    /** 号码是从通讯录或模板来的时,那个联系人名和当时的号码;号码改成别的就不再显示名字。只用来显示,不进拨号任务。 */
    private var contact by mutableStateOf("")
    private var contactNumber by mutableStateOf("")

    val sceneKind: PhoneCallScene? get() = PhoneCallScene.of(scene)

    /** 现在号码对应的联系人名(号码改过就为空)。 */
    val contactName: String
        get() = contact.takeIf { it.isNotBlank() && number.trim() == contactNumber }.orEmpty()

    /** 填一个选来的号码(通讯录或模板),带上联系人名。 */
    fun putNumber(value: String, name: String) {
        number = value
        contact = name
        contactNumber = value.trim()
    }

    /** Any typed character counts, whitespace included, so it can be cleared and undo never writes over it. */
    val hasContent: Boolean
        get() = number.isNotEmpty() || goal.isNotEmpty() || questions.isNotEmpty() ||
            context.isNotEmpty() || constraints.isNotEmpty() || scene.isNotEmpty()

    /** 套用 [t] 会不会换掉已经写的任务(号码不算)。 */
    fun wouldReplaceTask(t: CallTemplate): Boolean =
        (goal.isNotBlank() && goal.trim() != t.task.trim()) || questions.isNotBlank() || context.isNotBlank() || constraints.isNotBlank()

    /** 模板存的号码和已填的号码不同:套用前要问一句号码换不换。 */
    fun templateNumberConflict(t: CallTemplate): Boolean =
        t.number.isNotBlank() && number.isNotBlank() && CallPolicy.outgoingNumber(number) != CallPolicy.outgoingNumber(t.number)

    /** 套用通话模板:目标换成模板的任务、带上类别,补充交代清空,SIM 不动;[withNumber] 且模板存了号码时号码也换。 */
    fun useTemplate(t: CallTemplate, withNumber: Boolean = number.isBlank()) {
        goal = t.task
        scene = t.sceneKind?.id.orEmpty()
        questions = ""; context = ""; constraints = ""
        if (withNumber && t.number.isNotBlank()) putNumber(t.number, t.contact)
    }

    fun fill(number: String, brief: CallTaskBrief) {
        this.number = number
        goal = brief.goal
        questions = brief.questions.joinToString("\n")
        context = brief.context
        constraints = brief.constraints
        scene = brief.scene
        simOverride = null
        contact = ""; contactNumber = ""
    }

    fun snapshotFields(): List<String> = listOf(number, goal, questions, context, constraints, simOverride.orEmpty(), scene)

    fun pressDialKey(key: Char) { numberInput = replaceNumberSelection(numberInput, key.toString()) }

    fun pressDialBackspace() { numberInput = deleteNumberSelection(numberInput) }

    /**
     * Empties the written fields and hands back what was there, for an in-memory undo.
     * The SIM chosen for this call is not part of the text and stays as it is.
     */
    fun clearText(): ClearedCallTaskText? {
        if (!hasContent) return null
        val cleared = ClearedCallTaskText(number, goal, questions, context, constraints, scene, contactName)
        number = ""; goal = ""; questions = ""; context = ""; constraints = ""; scene = ""
        contact = ""; contactNumber = ""
        return cleared
    }

    /** Puts cleared text back, but never over anything the user has written since. */
    fun undoClear(cleared: ClearedCallTaskText): Boolean {
        if (hasContent) return false
        number = cleared.number; goal = cleared.goal; questions = cleared.questions
        context = cleared.context; constraints = cleared.constraints; scene = cleared.scene
        if (cleared.contact.isNotEmpty()) putNumber(cleared.number, cleared.contact)
        return true
    }

    companion object {
        val Saver = listSaver<CallTaskDraft, String>(
            save = { draft -> listOf(draft.number, draft.goal, draft.questions, draft.context,
                draft.constraints, draft.simOverride.orEmpty(), draft.scene, draft.contact, draft.contactNumber) },
            restore = { fields ->
                fields.takeIf { it.size == 6 || it.size == 9 }?.let {
                    CallTaskDraft().apply {
                        number = it[0]
                        goal = it[1]
                        questions = it[2]
                        context = it[3]
                        constraints = it[4]
                        simOverride = it[5].takeIf(String::isNotEmpty)
                        if (it.size == 9) { scene = it[6]; contact = it[7]; contactNumber = it[8] }
                    }
                }
            },
        )
    }
}

/** Text taken out by "clear draft"; lives only in memory and is never written to saved state. */
internal class ClearedCallTaskText(
    val number: String, val goal: String, val questions: String, val context: String, val constraints: String,
    val scene: String = "", val contact: String = "",
) {
    override fun toString(): String = "ClearedCallTaskText(redacted)"
}

internal data class CallTaskSubmission(
    val number: String, val simId: String?, val simLabel: String, val voiceName: String, val brief: CallTaskBrief,
    /** 号码对应的联系人名(通讯录或模板带来的),只在确认框里显示。 */
    val contact: String = "",
) {
    override fun toString(): String = "CallTaskSubmission(redacted)"
}

@Composable
internal fun CallTaskScreen(
    draft: CallTaskDraft, config: CallConfig, state: CallRuntimeState, ready: Boolean,
    editable: Boolean, canDial: Boolean, feedback: CallActionResult?,
    onSetup: () -> Unit, onConfirm: (CallTaskSubmission) -> Unit,
    onConfirmLocked: (CallTaskSubmission) -> Unit,
    voiceSummary: String,
    voiceBriefing: VoiceBriefingLauncher? = null,
    /** 通话模板;为 null 时(如锁屏拨号页)不出模板一行。 */
    templates: CallTemplateStore? = null,
    onTemplates: () -> Unit = {},
) {
    var showSims by rememberSaveable { mutableStateOf(false) }
    var review by remember { mutableStateOf<CallTaskSubmission?>(null) }
    var dialPadOpen by rememberSaveable { mutableStateOf(false) }
    // Undo is memory-only: a saved-state restore or process death never brings cleared text back.
    var cleared by remember(draft) { mutableStateOf<ClearedCallTaskText?>(null) }
    LaunchedEffect(draft, draft.hasContent) { if (draft.hasContent) cleared = null }
    val number = CallPolicy.outgoingNumber(draft.number)
    val goalLength = draft.goal.trim().length
    val maxGoal = CallTaskBrief.MAX_GOAL_CHARS
    var pendingQuestion by rememberSaveable { mutableStateOf("") }
    val savedQuestions = remember(draft.questions) { draft.questions.lineSequence().map(String::trim).filter(String::isNotEmpty).toList() }
    val questions = remember(savedQuestions, pendingQuestion) {
        val pending = pendingQuestion.trim()
        if (pending.isEmpty()) savedQuestions else savedQuestions + pending
    }
    val badQuestions = questions.size > CallTaskBrief.MAX_QUESTIONS ||
        questions.any { it.length > CallTaskBrief.MAX_QUESTION_CHARS }
    val contextLength = draft.context.trim().length
    val constraintsLength = draft.constraints.trim().length
    val preferred = state.simOptions.firstOrNull { it.id == config.defaultOutgoingSimId }
    // 单卡手机不出选卡一行,记着的卡换掉了也直接用这张
    val sim = CallPolicy.chooseOutgoingSim(state.simOptions, draft.simOverride, config.defaultOutgoingSimId)
        ?: state.simOptions.singleOrNull()
    val missingSim = stringResource(R.string.calls_task_pick_sim)
    val brief = remember(draft.goal, questions, draft.context, draft.constraints, draft.scene) {
        runCatching { CallTaskBrief(draft.goal, questions, draft.context, draft.constraints, draft.scene).validatedSnapshot() }.getOrNull()
    }

    feedback?.let { CallFeedback(it) }
    val numberError = draft.number.isNotBlank() && number == null
    // 从通讯录选号码(系统选择器,不要通讯录权限);选到拨不了的号码时在号码下面说一句
    var pickProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(draft.number) { pickProblem = null }
    val noPicker = stringResource(R.string.calls_pick_contact_none)
    val unusable = stringResource(R.string.calls_pick_contact_unusable)
    val pickContact = rememberPhoneContactPicker { picked ->
        when {
            picked == null -> pickProblem = noPicker
            picked.number == null -> pickProblem = unusable.format(picked.raw)
            else -> draft.putNumber(picked.number, picked.name)
        }
    }
    GroupCard(Modifier.testTag("call-task-fields")) {
        CallFieldRow(MikaIcons.Phone, draft.numberInput, { draft.numberInput = it }, stringResource(R.string.calls_number),
            editable, "call-number", error = when {
                numberError -> stringResource(R.string.calls_task_number_hint)
                else -> pickProblem
            }, note = draft.contactName.ifEmpty { null }) {
            Row {
                IconButton(onClick = pickContact, enabled = editable, modifier = Modifier.testTag("call-pick-contact")) {
                    Icon(MikaIcons.Person, stringResource(R.string.calls_pick_contact), tint = MikaTheme.colors.ink3)
                }
                IconButton(onClick = { dialPadOpen = !dialPadOpen }, enabled = editable, modifier = Modifier.testTag("call-dial-keypad-toggle")) {
                    Icon(MikaIcons.Keyboard, stringResource(if (dialPadOpen) R.string.calls_hide_dialpad else R.string.calls_show_dialpad),
                        tint = if (dialPadOpen) MikaTheme.colors.accent else MikaTheme.colors.ink3)
                }
            }
        }
        if (dialPadOpen) {
            Hairline()
            CallDialPad(editable, canDelete = draft.numberInput.selection.max > 0,
                onKey = draft::pressDialKey, onBackspace = draft::pressDialBackspace)
        }
        Hairline()
        CallFieldRow(MikaIcons.Doc, draft.goal, { draft.goal = it }, stringResource(R.string.calls_task_goal_example),
            editable, "call-task-goal", minLines = if (draft.goal.isEmpty()) 2 else 1, maxLines = 6,
            error = if (goalLength > maxGoal) stringResource(R.string.calls_task_limit, goalLength, maxGoal) else null)
        if (templates != null) CallTemplatePickerRow(templates, draft, editable, onTemplates)
    }

    val hasAnyContent = draft.hasContent || pendingQuestion.isNotBlank()
    val pendingUndo = cleared?.takeIf { !hasAnyContent }
    if (hasAnyContent || pendingUndo != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (pendingUndo != null) TextButton(onClick = { draft.undoClear(pendingUndo); cleared = null }, enabled = editable,
                modifier = Modifier.testTag("call-task-undo-clear")) { Text(stringResource(R.string.undo)) }
            else TextButton(onClick = { cleared = draft.clearText(); pendingQuestion = "" }, enabled = editable,
                modifier = Modifier.testTag("call-task-clear")) { Text(stringResource(R.string.calls_clear_draft)) }
        }
    }

    // 三个可选项收在一行里;填过的草稿(例如从记录里复用)直接展开
    val filledExtras = listOf(questions.isNotEmpty(), draft.context.isNotBlank(), draft.constraints.isNotBlank()).count { it }
    val anyExtra = filledExtras > 0
    var extrasOpen by rememberSaveable { mutableStateOf(false) }
    val showExtras = extrasOpen || anyExtra
    GroupCard {
        ListRow(if (showExtras) MikaIcons.ListChecks else MikaIcons.Plus,
            stringResource(R.string.calls_task_more), first = true, titleColor = MikaTheme.colors.ink,
            onClick = { if (!anyExtra) extrasOpen = !extrasOpen }.takeIf { !anyExtra },
            modifier = Modifier.testTag("call-task-more")) {
            if (filledExtras > 0) RowValue("$filledExtras/3")
            if (!anyExtra) CallExpandIcon(showExtras)
        }
        if (showExtras) {
            Hairline()
            CallQuestionsField(
                questions = savedQuestions,
                pending = pendingQuestion,
                onPendingChange = { pendingQuestion = it },
                onQuestionsChange = { draft.questions = it.joinToString("\n") },
                enabled = editable,
                error = if (badQuestions) stringResource(R.string.calls_task_questions_limit,
                    CallTaskBrief.MAX_QUESTIONS, CallTaskBrief.MAX_QUESTION_CHARS) else null,
            )
            Hairline()
            CallFieldRow(MikaIcons.Message, draft.context, { draft.context = it }, stringResource(R.string.calls_task_context),
                editable, "call-task-context", minLines = 1, maxLines = 5,
                error = if (contextLength > CallTaskBrief.MAX_CONTEXT_CHARS)
                    stringResource(R.string.calls_task_limit, contextLength, CallTaskBrief.MAX_CONTEXT_CHARS) else null)
            Hairline()
            CallFieldRow(MikaIcons.Key, draft.constraints, { draft.constraints = it }, stringResource(R.string.calls_task_constraints),
                editable, "call-task-constraints", minLines = 1, maxLines = 5,
                error = if (constraintsLength > CallTaskBrief.MAX_CONSTRAINT_CHARS)
                    stringResource(R.string.calls_task_limit, constraintsLength, CallTaskBrief.MAX_CONSTRAINT_CHARS) else null)
        }
    }

    // 通话语音在电话设置里;拨出卡只在双卡手机上要选
    if (state.simOptions.size > 1) GroupCard(Modifier.padding(top = 12.dp)) {
        val simValue = when {
            sim != null -> sim.label
            config.defaultOutgoingSimId != null && draft.simOverride == null -> stringResource(R.string.calls_sim_unavailable)
            else -> stringResource(R.string.calls_not_set)
        }
        ListRow(MikaIcons.Phone, stringResource(R.string.calls_sim), first = true,
            onClick = if (editable) ({ showSims = true }) else null, modifier = Modifier.testTag("call-task-sim")) {
            RowValue(simValue, if (sim == null) ValueTone.Warn else ValueTone.Plain)
            RowChevron()
        }
    }

    if (!ready) MikaButton(stringResource(R.string.calls_device_and_permissions), onSetup,
        Modifier.fillMaxWidth().padding(bottom = 10.dp), kind = ButtonKind.Tonal)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        MikaButton(
            stringResource(R.string.calls_task_review),
            {
                if (number != null && brief != null) {
                    review = CallTaskSubmission(number, sim?.id, sim?.label ?: missingSim, voiceSummary, brief, draft.contactName)
                }
            },
            Modifier.weight(1f).testTag("call-task-review"),
            enabled = editable && number != null && brief != null,
        )
        voiceBriefing?.let { voice ->
            val voiceLabel = stringResource(R.string.calls_voice_briefing_start)
            val canVoice = ready && canDial && editable && !voice.busy && number != null && sim != null
            Box(
                Modifier.size(MikaSize.Button).background(MikaTheme.colors.fill, CircleShape).clip(CircleShape)
                    .clickable(enabled = canVoice, onClickLabel = voiceLabel, role = Role.Button) {
                        if (number != null && sim != null) voice.start(number, sim.id, sim.label)
                    }
                    .alpha(if (canVoice) 1f else 0.4f)
                    .semantics { contentDescription = voiceLabel }
                    .testTag("call-task-voice"),
                contentAlignment = Alignment.Center,
            ) { Icon(MikaIcons.Mic, null, Modifier.size(22.dp), tint = MikaTheme.colors.ink) }
        }
    }
    Spacer(Modifier.height(4.dp))
    FooterNote(stringResource(R.string.calls_task_one_off))

    if (showSims) CallTaskSimDialog(
        state.simOptions, config.defaultOutgoingSimId, draft.simOverride,
        onChoose = { draft.simOverride = it; showSims = false }, onDismiss = { showSims = false },
    )
    review?.let { submission ->
        val allowed = ready && canDial && state.simOptions.any { it.id == submission.simId }
        CallTaskReviewDialog(
            submission, allowed,
            onDismiss = { review = null },
            onDial = { locked ->
                if (allowed) {
                    review = null
                    if (locked) onConfirmLocked(submission) else onConfirm(submission)
                }
            },
        )
    }
}

/**
 * 分组里的输入行:左边图标块,右边无边框的输入框(空时显示 [placeholder]),出错时下面一行红字。
 * 和同组的 [ListRow] 共用一条左边线。
 */
@Composable
private fun CallFieldRow(
    icon: ImageVector, value: String, onValue: (String) -> Unit, placeholder: String,
    enabled: Boolean, tag: String, minLines: Int = 1, maxLines: Int = 1, error: String? = null,
) {
    val single = maxLines == 1
    CallFieldRowFrame(icon, value.isEmpty(), placeholder, single, error) {
        BasicTextField(
            value, onValue, Modifier.fillMaxWidth().testTag(tag), enabled = enabled,
            singleLine = single, minLines = minLines, maxLines = maxLines,
            textStyle = MikaType.Body.copy(color = MikaTheme.colors.ink, textDirection = TextDirection.Content),
            cursorBrush = SolidColor(MikaTheme.colors.accent),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CallQuestionsField(
    questions: List<String>,
    pending: String,
    onPendingChange: (String) -> Unit,
    onQuestionsChange: (List<String>) -> Unit,
    enabled: Boolean,
    error: String? = null,
) {
    val c = MikaTheme.colors
    fun commitPending() {
        val trimmed = pending.trim()
        if (trimmed.isEmpty()) {
            if (pending.isNotEmpty()) onPendingChange("")
            return
        }
        if (questions.size >= CallTaskBrief.MAX_QUESTIONS) return
        if (trimmed !in questions) onQuestionsChange(questions + trimmed)
        onPendingChange("")
    }
    val canAdd = enabled && pending.isNotBlank() && questions.size < CallTaskBrief.MAX_QUESTIONS
    CallFieldRowFrame(
        icon = MikaIcons.Doc,
        empty = pending.isEmpty(),
        placeholder = stringResource(R.string.calls_task_questions),
        single = questions.isEmpty(),
        error = error,
        trailing = if (canAdd) ({
            IconButton(
                onClick = ::commitPending,
                modifier = Modifier.size(32.dp).testTag("call-task-question-add"),
            ) {
                Icon(MikaIcons.Plus, stringResource(R.string.calls_task_question_add), Modifier.size(18.dp), tint = c.accent)
            }
        }) else null,
    ) {
        Column(Modifier.fillMaxWidth()) {
            BasicTextField(
                value = pending,
                onValueChange = { raw ->
                    if (!raw.contains('\n')) {
                        onPendingChange(raw)
                    } else {
                        val parts = raw.split('\n')
                        val updated = questions.toMutableList()
                        for (line in parts.dropLast(1)) {
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty() && updated.size < CallTaskBrief.MAX_QUESTIONS && trimmed !in updated) {
                                updated += trimmed
                            }
                        }
                        if (updated != questions) onQuestionsChange(updated)
                        onPendingChange(parts.last())
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("call-task-questions"),
                enabled = enabled,
                singleLine = true,
                textStyle = MikaType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commitPending() }),
            )
            if (questions.isNotEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 124.dp).verticalScroll(rememberScrollState()),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        questions.forEachIndexed { index, item ->
                            Surface(
                                shape = MikaShapes.Chip,
                                color = c.fill,
                                border = BorderStroke(1.dp, c.ink3.copy(alpha = 0.22f)),
                            ) {
                                Row(
                                    Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        item,
                                        Modifier.weight(1f, fill = false).clickable(enabled = enabled && pending.isBlank()) {
                                            onPendingChange(item)
                                            onQuestionsChange(questions.filterIndexed { i, _ -> i != index })
                                        },
                                        style = MikaType.Caption,
                                        color = c.ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        MikaIcons.Close,
                                        stringResource(R.string.calls_task_question_remove, item),
                                        Modifier.size(16.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button) {
                                            onQuestionsChange(questions.filterIndexed { i, _ -> i != index })
                                        }.padding(2.dp),
                                        tint = c.ink3,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The number row: keeps the cursor/selection (the dial pad edits there), reads left to right, and has a [trailing] action. */
@Composable
private fun CallFieldRow(
    icon: ImageVector, value: TextFieldValue, onValue: (TextFieldValue) -> Unit, placeholder: String,
    enabled: Boolean, tag: String, error: String? = null, note: String? = null, trailing: @Composable () -> Unit,
) {
    CallFieldRowFrame(icon, value.text.isEmpty(), placeholder, single = true, error, trailing, note) {
        BasicTextField(
            value, onValue, Modifier.fillMaxWidth().testTag(tag), enabled = enabled, singleLine = true,
            textStyle = MikaType.Body.copy(color = MikaTheme.colors.ink, textDirection = TextDirection.Ltr),
            cursorBrush = SolidColor(MikaTheme.colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        )
    }
}

@Composable
private fun CallFieldRowFrame(
    icon: ImageVector, empty: Boolean, placeholder: String, single: Boolean, error: String?,
    trailing: (@Composable () -> Unit)? = null,
    /** 输入框下面一行灰字(号码对应的联系人名);有错误时显示错误。 */
    note: String? = null,
    field: @Composable () -> Unit,
) {
    val c = MikaTheme.colors
    val compact = single && error == null && note == null
    Row(
        Modifier.fillMaxWidth().heightIn(min = MikaSize.RowMin)
            .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = if (compact) 0.dp else 12.dp,
                bottom = if (compact) 0.dp else 12.dp),
        verticalAlignment = if (compact) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f).padding(top = if (compact) 0.dp else 5.dp)) {
            Box {
                if (empty) Text(placeholder, style = MikaType.Body, color = c.ink3)
                field()
            }
            error?.let { Text(it, Modifier.padding(top = 6.dp), style = MikaType.Caption, color = c.bad) }
                ?: note?.let { Text(it, Modifier.padding(top = 4.dp), style = MikaType.Caption, color = c.ink3) }
        }
        trailing?.invoke()
    }
}

/** Only edits the draft number at its cursor; dialling still goes through the review dialog. */
@Composable
private fun CallDialPad(enabled: Boolean, canDelete: Boolean, onKey: (Char) -> Unit, onBackspace: () -> Unit) {
    CallDialPadGrid(CallDialLayouts.number, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
        .testTag("call-dial-pad"), spacing = 6.dp) { key ->
        when (key) {
            CallDialKey.Backspace -> CallDialKeyButton(onBackspace, enabled && canDelete, "call-dial-backspace",
                minHeight = 48.dp, verticalPadding = 2.dp) {
                Text(stringResource(R.string.calls_delete_digit), style = MikaType.Body)
            }
            is CallDialKey.Symbol -> CallDialKeyButton({ onKey(key.char) }, enabled, "call-dial-key-${key.char}",
                minHeight = 48.dp, verticalPadding = 2.dp) {
                Text(key.char.toString(), style = MikaType.Title)
            }
        }
    }
}

@Composable
private fun CallTaskSimDialog(
    options: List<CallSim>, preferred: String?, selectedOverride: String?, onChoose: (String?) -> Unit, onDismiss: () -> Unit,
) {
    val remembered = options.firstOrNull { it.id == preferred }
    val platformDefault = options.singleOrNull { it.isDefault }
    MikaDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.calls_sim)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (remembered != null) RadioRow(
                    stringResource(R.string.calls_sim_preferred, remembered.label), selectedOverride == null,
                    onClick = { onChoose(null) }, first = true,
                )
                if (platformDefault != null && options.size > 1) RadioRow(
                    stringResource(R.string.calls_default), selectedOverride == "default",
                    onClick = { onChoose("default") }, first = remembered == null, subtitle = platformDefault.label,
                )
                options.forEachIndexed { index, option ->
                    RadioRow(option.label, selectedOverride == option.id, onClick = { onChoose(option.id) },
                        first = index == 0 && remembered == null && platformDefault == null)
                }
                if (options.isEmpty()) Text(stringResource(R.string.calls_task_pick_sim))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.calls_cancel)) } },
    )
}

@Composable
private fun CallTaskReviewDialog(submission: CallTaskSubmission, canDial: Boolean, onDismiss: () -> Unit, onDial: (Boolean) -> Unit) {
    var locked by remember { mutableStateOf(false) }
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.calls_task_review)) },
        modifier = Modifier.testTag("call-task-review-dialog"),
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                TaskReviewField(stringResource(R.string.calls_number), "\u2066${submission.number}\u2069" +
                    submission.contact.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
                TaskReviewField(stringResource(R.string.calls_sim), submission.simLabel)
                TaskReviewField(stringResource(R.string.calls_voice_title), submission.voiceName)
                TaskReviewField(stringResource(R.string.calls_task_goal), submission.brief.goal)
                if (submission.brief.questions.isNotEmpty()) {
                    TaskReviewField(stringResource(R.string.calls_task_questions),
                        submission.brief.questions.mapIndexed { index, question -> "${index + 1}. $question" }.joinToString("\n"))
                }
                if (submission.brief.context.isNotBlank()) TaskReviewField(stringResource(R.string.calls_task_context), submission.brief.context)
                if (submission.brief.constraints.isNotBlank()) TaskReviewField(stringResource(R.string.calls_task_constraints), submission.brief.constraints)
                submission.brief.sceneKind?.let { TaskReviewField(stringResource(R.string.call_templates_scene), sceneLabel(it)) }
                if (canDial) {
                    for (mode in listOf(false, true)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag(if (mode) "call-mode-lock" else "call-mode-now")
                            .selectable(selected = locked == mode, role = Role.RadioButton) { locked = mode },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RadioButton(selected = locked == mode, onClick = null)
                            Text(stringResource(if (mode) R.string.calls_task_dial_locked else R.string.calls_task_dial_now))
                        }
                    }
                }
                Text(stringResource(when {
                    !canDial -> R.string.calls_task_review_blocked
                    locked -> R.string.calls_task_dial_locked_note
                    else -> R.string.calls_task_confirm_note
                }),
                    style = MaterialTheme.typography.bodySmall, color = MikaTheme.colors.ink3)
            }
        },
        confirmButton = {
            TextButton(onClick = { onDial(locked) }, enabled = canDial,
                modifier = Modifier.testTag(if (locked) "call-dial-locked" else "call-dial")) {
                Text(stringResource(if (locked) R.string.calls_task_dial_locked_confirm else R.string.calls_task_confirm_dial))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("call-task-review-cancel")) {
                Text(stringResource(R.string.calls_task_back_to_edit))
            }
        },
    )
}

@Composable
private fun TaskReviewField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MikaTheme.colors.ink3)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
