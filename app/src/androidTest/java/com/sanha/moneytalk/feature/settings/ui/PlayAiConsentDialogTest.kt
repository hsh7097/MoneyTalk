package com.sanha.moneytalk.feature.settings.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayAiConsentDialogTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun consentRowOnlyOpensDisclosureWhenAvailable() {
        val state = mutableStateOf(SettingsUiState())
        val intents = mutableListOf<SettingsIntent>()
        compose.setContent {
            MoneyTalkTheme(themeMode = ThemeMode.LIGHT) {
                SettingsCategorySection(state.value, { intents.add(it) }, {}, {}, {})
            }
        }
        compose.onNodeWithTag("settings_play_ai").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(playAiGranted = false) }
        compose.onNodeWithTag("settings_play_ai").performClick()
        compose.runOnIdle { assertEquals(listOf(SettingsIntent.ShowPlayAiConsent), intents) }
    }

    @Test
    fun cancellationDoesNotGrantConsentAndExistingConsentCanBeWithdrawn() {
        val state = mutableStateOf(
            SettingsUiState(playAiGranted = false, activeDialog = SettingsDialog.PLAY_AI_CONSENT)
        )
        val intents = mutableListOf<SettingsIntent>()
        compose.setContent {
            MoneyTalkTheme(themeMode = ThemeMode.DARK) {
                SettingsDialogs(state.value, { intents.add(it) }, {}, {})
            }
        }
        compose.onNodeWithText(context.getString(R.string.settings_play_ai_consent_body)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.common_cancel)).performClick()
        compose.runOnIdle { assertEquals(listOf(SettingsIntent.DismissDialog), intents) }
        compose.onNodeWithText(context.getString(R.string.settings_play_ai_agree)).performClick()
        compose.runOnIdle {
            assertEquals(SettingsIntent.SetPlayAiConsent(true), intents.last())
            state.value = state.value.copy(playAiGranted = true)
        }
        compose.onNodeWithText(context.getString(R.string.settings_play_ai_withdraw)).performClick()
        compose.runOnIdle { assertEquals(SettingsIntent.SetPlayAiConsent(false), intents.last()) }
    }
}
