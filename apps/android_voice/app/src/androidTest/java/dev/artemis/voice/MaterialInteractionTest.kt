package dev.artemis.voice

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Authored for a device/emulator; these are not substitutes for visual/large-font/TalkBack audits. */
class MaterialInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun settingsSwitchExposesOneToggleAndChangesValue() {
        compose.setContent {
            var checked by remember { mutableStateOf(false) }
            ArtemisTheme { Surface { SwitchRow("Save evidence", "Stays on this phone", checked) { checked = it } } }
        }
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        compose.onNodeWithText("Save evidence").assertIsOff().performClick().assertIsOn()
    }

    @Test fun radioChoiceHasSingleSelectionSemantics() {
        compose.setContent {
            var choice by remember { mutableStateOf(0) }
            ArtemisTheme { Surface { Column {
                ChoiceRow("OpenAI", selected = choice == 0) { choice = 0 }
                ChoiceRow("Gemini", selected = choice == 1) { choice = 1 }
            } } }
        }
        compose.onNodeWithText("OpenAI").assertIsSelected()
        compose.onNodeWithText("Gemini").performClick().assertIsSelected()
        compose.onNodeWithText("OpenAI").assertIsNotSelected()
    }

    @Test fun disabledChoiceDoesNotDispatch() {
        var calls = 0
        compose.setContent { ArtemisTheme { ChoiceRow("Locked provider", selected = false, enabled = false) { calls++ } } }
        compose.onNodeWithText("Locked provider").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(0, calls) }
    }

    @Test fun settingsRemainToggleableWithLargeTextAndRtlDirection() {
        compose.setContent {
            var checked by remember { mutableStateOf(false) }
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f), LocalLayoutDirection provides LayoutDirection.Rtl) {
                ArtemisTheme { Surface { SwitchRow("Save evidence", "Local task records", checked) { checked = it } } }
            }
        }
        compose.onNodeWithText("Save evidence").assertIsDisplayed().performClick().assertIsOn()
    }

    @Test fun persistentStopBarInvokesStopRatherThanNavigation() {
        var stopCalls = 0
        var navigationCalls = 0
        compose.setContent { ArtemisTheme { TaskControlBar(AssistantState(running = true), false, onPause = {},
            onStop = { stopCalls++ }, onViewTask = { navigationCalls++ }) } }
        compose.onNodeWithText("Stop task").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, stopCalls); assertEquals(0, navigationCalls) }
    }
}
