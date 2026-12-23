package com.wangzan101.mika.skills.ui

import android.content.Context
import com.wangzan101.mika.ui.components.LoadingNote
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.learn.skills.ImportCandidate
import com.wangzan101.mika.core.learn.skills.SkillOrigin
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.memory.ui.MemoryViewModel
import com.wangzan101.mika.skills.SkillImportFlow
import com.wangzan101.mika.ui.MainActivity
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** 打开导入页时带的东西:输入框预填的文字,或系统分享来的一个文件。 */
data class SkillImportRequest(val text: String? = null, val fileName: String? = null, val bytes: ByteArray? = null)

/**
 * 「导入技能」页:粘链接或全文、选文件、选文件夹 → 找到的技能(多选、搜索)→ 单份预览(来源、许可、文件、要装什么、
 * 修正和提示、渲染后的正文)→「加入试用」直接进试用。[autoSource] 给了就不显示输入框、直接读它(技能市场)。
 */
@Composable
internal fun SkillImportScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    title: String = stringResource(R.string.skills_import),
    request: SkillImportRequest? = null,
    autoSource: String? = null,
    autoKind: String? = null,
    header: (@Composable () -> Unit)? = null,
) {
    val flow = vm.importFlow ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf(request?.text.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember(autoSource) { mutableStateOf<SkillImportFlow.Loaded?>(null) }
    var selected by remember(loaded) { mutableStateOf(loaded?.candidates.orEmpty().filter { it.blocked == null && loaded!!.candidates.size <= 10 }.map { it.name }.toSet()) }
    var previewing by remember(loaded) { mutableStateOf(loaded?.candidates?.singleOrNull()) }
    var query by remember(loaded) { mutableStateOf("") }

    fun run(load: () -> SkillImportFlow.Loaded) {
        loading = true; error = null
        scope.launch {
            try {
                val l = withContext(Dispatchers.IO) { load() }
                if (l.candidates.isEmpty()) error = tr(R.string.skill_import_none) else loaded = l
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                error = tr(R.string.skill_import_unsupported)
            } catch (e: IOException) {
                error = tr(R.string.skill_import_failed, e.message ?: e.javaClass.simpleName)
            } finally {
                loading = false
            }
        }
    }

    fun add(list: List<ImportCandidate>) {
        val l = loaded ?: return
        scope.launch {
            val names = withContext(Dispatchers.IO) { flow.add(list, l.origin) }
            vm.importedSkills(names.size)
            onBack()
        }
    }

    LaunchedEffect(autoSource, request) {
        when {
            autoSource != null -> run { flow.load(autoSource, autoKind) }
            request?.bytes != null -> run { flow.loadBytes(request.fileName ?: "SKILL.md", request.bytes, SkillOrigin.KIND_SHARE) }
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run { SkillImportFlow.readUri(context, uri).let { (name, bytes) -> flow.loadBytes(name, bytes, SkillOrigin.KIND_FILE) } }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) run { SkillImportFlow.readTree(context, uri).let { (name, files) -> flow.loadFolder(name, files) } }
    }

    val l = loaded
    val p = previewing
    val back: () -> Unit = {
        when {
            p != null && (l?.candidates?.size ?: 0) > 1 -> previewing = null
            l != null && autoSource == null -> loaded = null
            else -> onBack()
        }
    }
    BackHandler(onBack = back)

    SubPage(p?.display ?: title, back) {
        header?.invoke()
        when {
            p != null && l != null -> Preview(flow, l.origin, p, onAdd = { add(listOf(p)) }, onRewrite = { rewrite(context, p); onBack() }, onCancel = back)
            l != null -> {
                GroupLabel(stringResource(R.string.skill_import_found, l.candidates.size))
                if (l.candidates.size > 8) SearchField(query, { query = it }, stringResource(R.string.search))
                val q = query.trim()
                val matches = l.candidates.filter { q.isEmpty() || it.display.contains(q, true) || it.name.contains(q, true) || it.meta.description.contains(q, true) }
                GroupCard {
                    matches.take(300).forEachIndexed { i, c ->
                        val notes = listOfNotNull(
                            c.blocked?.let(::blockedLabel),
                            tr(R.string.skill_import_nonstandard).takeIf { !c.standard },
                            c.warnings.takeIf { it.isNotEmpty() }?.joinToString(" · ", transform = ::warningLabel),
                        ).joinToString(" · ").ifEmpty { null }
                        ListRow(null, c.display, c.meta.description.take(160).ifEmpty { null }, first = i == 0, detail = notes,
                            detailColor = if (c.blocked != null || "sensitive" in c.warnings) MikaTheme.colors.warn else MikaTheme.colors.ink3,
                            onClick = { previewing = c }, modifier = Modifier.testTag("import-candidate")) {
                            Checkbox(c.name in selected, { on -> selected = if (on) selected + c.name else selected - c.name }, enabled = c.blocked == null)
                        }
                    }
                }
                RowActions(Modifier.padding(top = 12.dp)) {
                    MikaButton(stringResource(R.string.skill_import_add_selected, selected.size),
                        { add(l.candidates.filter { it.name in selected }) }, enabled = selected.isNotEmpty())
                }
            }
            else -> {
                if (autoSource == null) {
                    KeyboardDismissArea {
                        Column {
                            Text(stringResource(R.string.skill_import_hint), Modifier.padding(horizontal = 4.dp, vertical = 8.dp), style = MikaType.Hint, color = MikaTheme.colors.ink3)
                            MikaTextField(input, { input = it; error = null },
                                Modifier.fillMaxWidth().heightIn(min = 160.dp).keepsKeyboard().testTag("skill-import"))
                        }
                    }
                    RowActions(Modifier.padding(top = 12.dp)) {
                        MikaButton(stringResource(R.string.skill_import_read), { run { flow.load(input) } }, enabled = input.isNotBlank() && !loading, size = ButtonSize.Small)
                        MikaButton(stringResource(R.string.skill_import_pick_file), { pickFile.launch(arrayOf("*/*")) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !loading)
                        MikaButton(stringResource(R.string.skill_import_pick_folder), { pickFolder.launch(null) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !loading)
                    }
                }
                if (loading) LoadingNote()
                error?.let { e ->
                    Text(e, Modifier.padding(horizontal = 4.dp, vertical = 8.dp), style = MikaType.Hint, color = MikaTheme.colors.bad)
                    if (autoSource != null) RowActions { MikaButton(stringResource(R.string.retry), { run { flow.load(autoSource, autoKind) } }) }
                }
            }
        }
    }
}

/** 单份技能的预览:来源、许可、要求、文件、要装的、MCP、修正、提示,再加渲染后的正文。 */
@Composable
private fun Preview(flow: SkillImportFlow, origin: SkillOrigin, c: ImportCandidate, onAdd: () -> Unit, onRewrite: () -> Unit, onCancel: () -> Unit) {
    val installs = remember(c) { flow.installs(c) }
    GroupCard {
        if (c.meta.description.isNotBlank()) Text(c.meta.description, Modifier.padding(16.dp), style = MikaType.Caption, color = MikaTheme.colors.ink2)
        ListRow(null, stringResource(R.string.skill_import_source), origin.copy(path = c.path).label(), first = c.meta.description.isBlank())
        c.meta.license?.let { ListRow(null, stringResource(R.string.skill_import_license), it.take(200)) }
        c.meta.compatibility?.let { ListRow(null, stringResource(R.string.skill_import_requires), it.take(300)) }
        if (c.files.isNotEmpty()) ListRow(null, stringResource(R.string.skill_import_files),
            (listOf("SKILL.md") + c.files.keys.sorted()).let { f -> f.take(20).joinToString("\n") + if (f.size > 20) "\n…（${f.size}）" else "" })
        if (installs.isNotEmpty()) ListRow(null, stringResource(R.string.skill_import_installs), installs.joinToString(", "))
        if (c.mcp.isNotEmpty()) ListRow(null, stringResource(R.string.skill_import_mcp), c.mcp.joinToString(", "))
        if (c.fixes.isNotEmpty()) ListRow(null, stringResource(R.string.skill_import_fixes), c.fixes.joinToString("\n", transform = ::fixLabel))
        if (c.warnings.isNotEmpty()) ListRow(null, stringResource(R.string.skill_import_warnings), c.warnings.joinToString("\n", transform = ::warningLabel),
            detailColor = MikaTheme.colors.warn)
        c.blocked?.let { ListRow(null, stringResource(R.string.skill_import_blocked), blockedLabel(it), titleColor = MikaTheme.colors.bad) }
    }
    // 按钮放在正文前:长技能不用翻到底才能加入
    RowActions(Modifier.padding(top = 12.dp)) {
        MikaButton(stringResource(R.string.skill_import_add), onAdd, enabled = c.blocked == null, size = ButtonSize.Small)
        MikaButton(stringResource(R.string.skill_import_rewrite), onRewrite, kind = ButtonKind.Tonal, size = ButtonSize.Small)
        MikaButton(stringResource(R.string.cancel), onCancel, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
    GroupCard(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { SkillReadingView(c.meta.body.ifBlank { c.markdown }) }
    }
}

/** 规则处理不了时的兜底:把原文交给对话,让 Mika 改写成自己的格式另存一份(原样那份不动)。 */
private fun rewrite(context: Context, c: ImportCandidate) {
    val text = tr(R.string.skill_rewrite_prompt, c.markdown.take(90_000))
    context.startActivity(Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java)
        .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
}

internal fun fixLabel(code: String): String = when (code) {
    "line_endings" -> tr(R.string.skill_fix_line_endings)
    "skill_file_renamed" -> tr(R.string.skill_fix_skill_file_renamed)
    "name_from_path" -> tr(R.string.skill_fix_name_from_path)
    "name_normalized" -> tr(R.string.skill_fix_name_normalized)
    "no_header" -> tr(R.string.skill_fix_no_header)
    "yaml_lenient" -> tr(R.string.skill_fix_yaml_lenient)
    "field_alias" -> tr(R.string.skill_fix_field_alias)
    "description_from_body" -> tr(R.string.skill_fix_description_from_body)
    "when_to_use_joined" -> tr(R.string.skill_fix_when_to_use_joined)
    "cursor_rule" -> tr(R.string.skill_fix_cursor_rule)
    "claude_command" -> tr(R.string.skill_fix_claude_command)
    "claude_agent" -> tr(R.string.skill_fix_claude_agent)
    "readme_main" -> tr(R.string.skill_fix_readme_main)
    "single_markdown" -> tr(R.string.skill_fix_single_markdown)
    "codex_metadata" -> tr(R.string.skill_fix_codex_metadata)
    "name_deduplicated" -> tr(R.string.skill_fix_name_deduplicated)
    else -> code
}

internal fun warningLabel(code: String): String = when (code) {
    "description_long" -> tr(R.string.skill_warn_description_long)
    "body_long" -> tr(R.string.skill_warn_body_long)
    "sensitive" -> tr(R.string.skill_warn_sensitive)
    "needs_mcp" -> tr(R.string.skill_warn_needs_mcp)
    else -> code
}

private fun blockedLabel(code: String): String = when (code) {
    "empty" -> tr(R.string.skill_blocked_empty)
    "too_large" -> tr(R.string.skill_blocked_too_large)
    "too_many_files" -> tr(R.string.skill_blocked_too_many_files)
    else -> code
}
