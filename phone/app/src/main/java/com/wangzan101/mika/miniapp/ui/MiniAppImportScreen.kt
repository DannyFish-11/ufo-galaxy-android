package com.wangzan101.mika.miniapp.ui

import com.wangzan101.mika.diag.MikaLog
import android.text.format.Formatter
import com.wangzan101.mika.ui.components.ErrorNote
import com.wangzan101.mika.ui.components.LoadingNote
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.ActionKind
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.DataCheck
import com.wangzan101.mika.core.miniapp.DataProblem
import com.wangzan101.mika.core.miniapp.PackageException
import com.wangzan101.mika.core.miniapp.PackageProblem
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.miniapp.MiniAppTransfer
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 导入页（设计稿 §12.2）：别人给的小应用先在这里给人看全——名字、说明、记哪些数据、能做什么（联网、AI、交给 Mika、
 * 脚本、读通知）、数据来源（一律先关着）、交给 Mika 的目标原文、带不带数据和条数、包多大——用户点「添加」才装。
 * 读包、核对数据都在后台；清单检查不过时列出问题、不能添加。
 */
@Composable
internal fun MiniAppImportScreen(
    origin: AppOrigin,
    load: suspend () -> Result<ByteArray>,
    onBack: () -> Unit,
    onAdded: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by produceState<Result<MiniAppTransfer.Preview>?>(null) {
        value = try {
            load().fold({ MiniAppTransfer.preview(context, it) }, { Result.failure(it) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        // 界面只说原因的大类，英文细节留在日志里
        value?.exceptionOrNull()?.let { MikaLog.w(TAG, "package not readable", it) }
    }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    SubPage(stringResource(R.string.miniapp_import_title), onBack) {
        val result = state
        when {
            result == null -> LoadingNote()
            result.isFailure -> ErrorNote(unreadable(result.exceptionOrNull()), Modifier.testTag("miniapp-import-unreadable"))
            else -> {
                val p = result.getOrThrow()
                Details(p, origin)
                problem?.let { FooterNote(it, color = MikaTheme.colors.bad) }
                RowActions {
                    MikaButton(stringResource(R.string.add), {
                        busy = true
                        problem = null
                        scope.launch {
                            val r = try {
                                MiniAppTransfer.install(context, p.content, origin)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                problem = context.getString(R.string.miniapp_import_failed, e.message ?: e.javaClass.simpleName)
                                busy = false
                                return@launch
                            }
                            when (val o = r.outcome) {
                                is SaveOutcome.Saved -> {
                                    val name = o.entry.name
                                    val text = r.dataError?.let { context.getString(R.string.miniapp_import_done_data_failed, name, context.getString(dataReason(it))) }
                                        ?: context.getString(R.string.miniapp_import_done, name)
                                    Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                                    onAdded(o.entry.id)
                                }
                                is SaveOutcome.ProbeFailed -> problem = context.getString(R.string.miniapp_import_probe_failed, o.errors.joinToString("; "))
                                is SaveOutcome.Invalid -> problem = context.getString(R.string.miniapp_import_failed, o.issues.joinToString("; "))
                                else -> problem = context.getString(R.string.miniapp_import_failed, o.toString())
                            }
                            busy = false
                        }
                    }, enabled = p.issues.isEmpty() && !busy, modifier = Modifier.testTag("miniapp-import-add"))
                }
            }
        }
    }
}

@Composable
private fun Details(p: MiniAppTransfer.Preview, origin: AppOrigin) {
    val context = LocalContext.current
    val m = p.content.manifest
    val c = MikaTheme.colors
    GroupCard {
        ListRow(
            MikaIcons.Apps, m.name, m.description.ifBlank { null }, first = true,
            detail = stringResource(if (origin == AppOrigin.Directory) R.string.miniapp_import_source_directory else R.string.miniapp_import_source_file),
        )
    }
    if (p.issues.isNotEmpty()) {
        GroupLabel(stringResource(R.string.miniapp_import_invalid))
        GroupCard {
            p.issues.forEachIndexed { i, issue -> ListRow(null, issue, first = i == 0, titleColor = c.bad) }
        }
    }

    if (m.tables.isNotEmpty()) {
        GroupLabel(stringResource(R.string.miniapp_import_section_tables))
        GroupCard {
            m.tables.entries.forEachIndexed { i, (name, t) ->
                ListRow(null, name, t.columns.entries.joinToString(", ") { (col, d) -> "$col (${d.type.name})" }, first = i == 0)
            }
        }
    }

    GroupLabel(stringResource(R.string.miniapp_import_section_uses))
    GroupCard {
        val uses = buildList {
            if ("net" in m.uses) add(stringResource(R.string.miniapp_import_use_net))
            if ("ai" in m.uses) add(stringResource(R.string.miniapp_import_use_ai))
            if ("task" in m.uses) add(stringResource(R.string.miniapp_import_use_task))
            if ("script" in m.uses) add(stringResource(R.string.miniapp_import_use_script))
            if (m.feeds.any { it.on.notification != null }) add(stringResource(R.string.miniapp_import_use_notifications))
        }
        if (uses.isEmpty()) ListRow(null, stringResource(R.string.miniapp_import_uses_none), first = true)
        uses.forEachIndexed { i, u -> ListRow(null, u, first = i == 0) }
    }

    if (m.feeds.isNotEmpty()) {
        GroupLabel(stringResource(R.string.miniapp_import_section_feeds))
        GroupCard {
            m.feeds.forEachIndexed { i, f ->
                // 目标原文照登，不改写：用户看到的就是会交给 Mika 的
                ListRow(null, f.title, describe(f, emptyList()), first = i == 0, detail = f.goal ?: f.on.notification?.match)
            }
        }
    }

    val goals = m.actions.filterValues { it.kind == ActionKind.ask_mika && it.goal != null }
    if (goals.isNotEmpty()) {
        GroupLabel(stringResource(R.string.miniapp_import_section_goals))
        GroupCard {
            goals.values.forEachIndexed { i, a -> ListRow(null, a.title, a.goal, first = i == 0) }
        }
    }

    GroupLabel(stringResource(R.string.miniapp_import_section_package))
    GroupCard {
        ListRow(null, stringResource(R.string.miniapp_import_size, Formatter.formatShortFileSize(context, p.size)), first = true)
        val data = when (val d = p.data) {
            null -> stringResource(R.string.miniapp_import_data_none)
            is DataCheck.Usable -> stringResource(R.string.miniapp_import_data_rows, d.total)
            is DataCheck.Unusable -> stringResource(R.string.miniapp_import_data_unusable, stringResource(dataReason(d.problem)))
        }
        ListRow(null, data, titleColor = if (p.data is DataCheck.Unusable) c.bad else Color.Unspecified)
        // 对不上的旧值（多半是改过结构留下的）先说清楚：置空几个、跳过几条
        (p.data as? DataCheck.Usable)?.let { d ->
            if (d.nulled > 0) ListRow(null, stringResource(R.string.miniapp_import_data_nulled, d.nulled), titleColor = c.warn)
            if (d.skipped > 0) ListRow(null, stringResource(R.string.miniapp_import_data_skipped, d.skipped), titleColor = c.warn)
        }
    }
}

private const val TAG = "MiniAppImport"

/** 包读不了时给人看的一句话：按原因的大类说，读文件本身出错（不是包的问题）时说读不了。 */
@Composable
private fun unreadable(e: Throwable?): String {
    val p = (e as? PackageException)?.problem
    if (p == PackageProblem.Empty) return stringResource(R.string.miniapp_import_nothing)
    val why = when (p) {
        PackageProblem.TooLarge -> R.string.miniapp_import_why_too_large
        PackageProblem.NewerFormat -> R.string.miniapp_import_why_newer
        PackageProblem.NotAllowed -> R.string.miniapp_import_why_not_allowed
        PackageProblem.Invalid, PackageProblem.Empty -> R.string.miniapp_import_why_invalid
        null -> R.string.miniapp_import_why_read_failed
    }
    return stringResource(R.string.miniapp_import_unreadable, stringResource(why))
}

/** 数据用不了的原因在当地语言里的说法。 */
private fun dataReason(p: DataProblem): Int = when (p) {
    DataProblem.Unreadable -> R.string.miniapp_import_data_why_unreadable
    DataProblem.Damaged -> R.string.miniapp_import_data_why_damaged
    DataProblem.MissingTable -> R.string.miniapp_import_data_why_missing_table
    DataProblem.NotPlainTable -> R.string.miniapp_import_data_why_not_plain_table
    DataProblem.ColumnMismatch -> R.string.miniapp_import_data_why_columns
    DataProblem.WrongValue -> R.string.miniapp_import_data_why_values
    DataProblem.RepeatedId -> R.string.miniapp_import_data_why_repeated_id
    DataProblem.CopyFailed -> R.string.miniapp_import_data_why_copy_failed
}
