package com.wangzan101.mika.settings.ui.models

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.GroupMember
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.ModelGroup
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderPresets
import com.wangzan101.mika.settings.RoleChoices
import com.wangzan101.mika.ui.awaitOne
import com.wangzan101.mika.ui.components.PlainListTheme
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 模型组编辑页:空成员态、成员行图标操作、添加成员弹窗的筛选。 */
@RunWith(AndroidJUnit4::class)
class ModelGroupScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
    private val form = AddForm.of(ProviderPresets.all.first())
    private val ds = Provider(
        "p1", "DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com",
        listOf(ListedModel("deepseek-chat"), ListedModel("deepseek-reasoner")),
    )
    private val qw = Provider(
        "p2", "通义千问", ProviderConfig.Kind.OpenAiCompat, "https://dashscope.aliyuncs.com/compatible-mode/v1",
        listOf(ListedModel("qwen-max")),
    )
    private val cChat = ProviderConfig("c1", ds.kind, ds.baseUrl, "deepseek-chat", caps, ds.name, ds.id)
    private val cReasoner = ProviderConfig("c2", ds.kind, ds.baseUrl, "deepseek-reasoner", caps, ds.name, ds.id)
    private val cQwen = ProviderConfig("c3", qw.kind, qw.baseUrl, "qwen-max", caps, qw.name, qw.id)

    private fun ui(
        providers: List<Provider> = listOf(ds, qw),
        configs: List<ProviderConfig> = listOf(cChat, cReasoner, cQwen),
        roles: RoleChoices = RoleChoices(),
        groups: List<ModelGroup> = emptyList(),
    ) = ModelSetupUi(form, providers = providers, configs = configs, roles = roles, groups = groups)

    @Test fun editorShowsEmptyMembersStateUntilFirstMemberIsAdded() {
        var saved: ModelGroup? = null
        compose.setContent {
            MikaTheme {
                PlainListTheme {
                    ModelGroupEditorScreen(
                        ui(), groupId = null, onBack = {},
                        onSave = { saved = it; true },
                        onDelete = {},
                        ensureConfig = { pid, m ->
                            when (pid to m) {
                                ds.id to "deepseek-chat" -> cChat.id
                                qw.id to "qwen-max" -> cQwen.id
                                else -> null
                            }
                        },
                    )
                }
            }
        }
        compose.onNodeWithTag("group-members-empty").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("group-name").performScrollTo().performTextInput("主力组")
        compose.onNodeWithTag("group-save").performScrollTo().assertIsNotEnabled()

        compose.onNodeWithTag("group-add-member").performScrollTo().performClick()
        compose.onNodeWithTag("group-add-option-p1-deepseek-chat").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("group-members-empty").assertDoesNotExist()
        // 只有一个成员时不显示上移/下移
        compose.onNodeWithTag("group-up-0").assertDoesNotExist()
        compose.onNodeWithTag("group-save").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("主力组", saved?.name)
            assertEquals(listOf("c1"), saved?.members?.map { it.configId })
        }
    }

    @Test fun editorReordersTogglesOpensContextAndRemovesMembers() {
        val g = ModelGroup("g1", "双备援", members = listOf(GroupMember("c1"), GroupMember("c3")))
        var saved: ModelGroup? = null
        compose.setContent {
            MikaTheme {
                PlainListTheme {
                    ModelGroupEditorScreen(
                        ui(groups = listOf(g)), groupId = "g1", onBack = {},
                        onSave = { saved = it; true },
                        onDelete = {},
                        ensureConfig = { _, _ -> null },
                    )
                }
            }
        }
        compose.onNodeWithTag("group-up-0").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("group-down-0").assertIsEnabled()
        compose.onNodeWithTag("group-up-1").performScrollTo().assertIsEnabled().performClick()
        compose.onNode(hasText("qwen-max") and hasAnyAncestor(hasTestTag("group-member-0"))).assertIsDisplayed()

        compose.onNodeWithTag("group-member-toggle-1").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("group-member-toggle-1").assertIsOff()

        compose.onNodeWithTag("group-context-0").performScrollTo().performClick()
        compose.onNodeWithTag("group-context-window").assertIsDisplayed()
        compose.awaitOne(ModelsCopy.CANCEL, inDialog = true).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("group-remove-1").performScrollTo().performClick()
        compose.onNodeWithTag("group-member-1").assertDoesNotExist()

        compose.onNodeWithTag("group-save").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("c3"), saved?.members?.map { it.configId })
        }
    }

    @Test fun addMemberDialogFiltersManyModelsAndHidesExhaustedProviders() {
        val many = Provider(
            "p-big", "Big", ProviderConfig.Kind.OpenAiCompat, "https://api.big.test/v1",
            (1..10).map { ListedModel("model-$it") },
        )
        val single = Provider(
            "p-small", "Small", ProviderConfig.Kind.OpenAiCompat, "https://api.small.test/v1",
            listOf(ListedModel("only-one")),
        )
        val cfgOnly = ProviderConfig("c-only", single.kind, single.baseUrl, "only-one", caps, single.name, single.id)
        val group = ModelGroup("g1", "过滤测试", members = listOf(GroupMember("c-only")))

        compose.setContent {
            MikaTheme {
                PlainListTheme {
                    ModelGroupEditorScreen(
                        ui(providers = listOf(single, many), configs = listOf(cfgOnly), groups = listOf(group)),
                        groupId = "g1", onBack = {}, onSave = { true }, onDelete = {}, ensureConfig = { _, _ -> null },
                    )
                }
            }
        }
        compose.onNodeWithTag("group-add-member").performScrollTo().performClick()
        // Small 的唯一模型已在组里,不再出现悬空的服务商标题
        compose.onNode(hasText("Small") and hasAnyAncestor(isDialog())).assertDoesNotExist()
        compose.onNodeWithTag("group-member-filter").performTextInput("model-10")
        compose.onNodeWithTag("group-add-option-p-big-model-10").assertIsDisplayed()
        compose.onNodeWithTag("group-add-option-p-big-model-1").assertDoesNotExist()

        compose.onNodeWithTag("group-member-filter").performTextReplacement("missing")
        compose.onNodeWithTag("group-member-no-match").assertIsDisplayed()
        compose.onNodeWithTag("group-member-filter-clear").performClick()
        compose.onNodeWithTag("group-add-option-p-big-model-1").assertIsDisplayed()
    }

}
