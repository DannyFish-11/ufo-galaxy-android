package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderPresets
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 填 Key 页:地址跟着胶囊变,测试没通过才给「直接保存」,存好后列出拿到的模型;本地、自定义、Cloudflare 也用这一页。 */
@RunWith(AndroidJUnit4::class)
class VendorKeyFormTest {
    @get:Rule val compose = createComposeRule()
    private val zhipu = Vendors.byId("zhipu")!!
    private var ui by mutableStateOf(ModelSetupUi(form = AddForm.of(AddForm.presetFor("智谱"))))

    private fun show(presets: List<String> = zhipu.presets, vendor: com.wangzan101.mika.settings.Vendor? = zhipu) {
        val actions = ModelSetupActions(selectPreset = { l -> ui = ui.copy(form = AddForm.of(AddForm.presetFor(l))) })
        compose.setContent {
            MikaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    VendorKeyForm(ui, actions, presets, vendor, VendorFormActions(
                        useCustomUrl = { ui = ui.copy(form = ui.form.copy(customUrl = true)) }, testAndSave = {}, done = {},
                    ))
                }
            }
        }
    }

    @Test fun addressFollowsThePresetChip() {
        show()
        compose.onNodeWithTag("vendor-base-url").assertTextEquals("https://open.bigmodel.cn/api/paas/v4")
        compose.onNodeWithTag("preset-智谱 Coding Plan").performClick()
        compose.onNodeWithTag("vendor-base-url").assertTextEquals("https://open.bigmodel.cn/api/coding/paas/v4")
        compose.onNodeWithTag("preset-custom-url").performClick()
        compose.onNodeWithTag("vendor-base-url").assertDoesNotExist()
        compose.onNodeWithTag("setup-base-url").assertExists()
    }

    @Test fun saveUntestedOnlyAfterAFailedTest() {
        show()
        compose.onNodeWithTag("setup-save-untested").assertDoesNotExist()
        ui = ui.copy(form = ui.form.copy(test = ListState.Failed("401")))
        compose.onNodeWithTag("setup-test-failed").performScrollTo()
        compose.onNodeWithTag("setup-save-untested").performScrollTo()
    }

    @Test fun savedShowsChatAndOtherModels() {
        val models = (1..8).map { ListedModel("glm-$it") } + ListedModel("embedding-3") + ListedModel("cogview-4")
        val p = Provider("p1", "智谱", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/paas/v4", models)
        ui = ui.copy(providers = listOf(p), saved = SavedProvider("p1", fromCatalog = false))
        show()
        compose.onNodeWithTag("vendor-saved").assertExists()
        compose.onNodeWithTag("vendor-chat-all").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-other").performScrollTo()
        compose.onNodeWithTag("vendor-done").performScrollTo()
    }

    @Test fun localModelsOfferBothPresetsWithAnEditableAddress() {
        ui = ModelSetupUi(form = AddForm.of(AddForm.presetFor("Ollama")))
        show(listOf("Ollama", "LM Studio"), null)
        compose.onNodeWithTag("setup-base-url").assertExists()
        compose.onNodeWithTag("preset-custom-url").assertDoesNotExist()
        compose.onNodeWithTag("setup-self-hosted").performScrollTo()
        compose.onNodeWithTag("preset-LM Studio").performClick()
        compose.onNodeWithTag("setup-base-url").assertExists()
    }

    @Test fun customEndpointAsksForKindAddressAndName() {
        ui = ModelSetupUi(form = AddForm.of(ProviderPresets.custom))
        show(listOf(ProviderPresets.custom.label), null)
        compose.onNodeWithTag("setup-base-url").assertExists()
        compose.onNodeWithTag("setup-name").assertExists()
        compose.onNodeWithTag("setup-nickname").assertDoesNotExist()
        compose.onNodeWithTag("preset-custom-url").assertDoesNotExist()
    }

    @Test fun cloudflareAsksForTheAccountId() {
        val cf = Vendors.byId("cloudflare")!!
        ui = ModelSetupUi(form = AddForm.of(AddForm.presetFor("Cloudflare Workers AI")))
        show(cf.presets, cf)
        compose.onNodeWithTag("setup-account-id").assertExists()
        compose.onNodeWithTag("setup-base-url").assertDoesNotExist()
        compose.onNodeWithTag("preset-custom-url").assertDoesNotExist()
    }
}
