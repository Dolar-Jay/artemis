package dev.artemis.voice

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** No network request or real key. Device tests for the Android-owned session boundary. */
class ProviderKeyFlowDeviceTest {
    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    @Test fun consentIsRequiredBeforeAConnectionCheck() = onMain {
        AppState.update { it.copy(running = false) }
        val model = AssistantViewModel(ApplicationProvider.getApplicationContext<Application>())
        model.key("fake-test-key")
        model.checkConnection()
        assertEquals(ConnectionCheckPhase.FAILED, model.state.value.connectionCheck.phase)
        assertFalse(model.state.value.cloudConsent)
        model.key("")
    }

    @Test fun providerSwitchClearsSessionKeyConsentAndPreviousCheck() = onMain {
        AppState.update { it.copy(running = false) }
        val model = AssistantViewModel(ApplicationProvider.getApplicationContext<Application>())
        model.key("fake-test-key")
        model.checkConnection() // Consent is absent, so this fails locally without network.
        model.consent(true)
        model.provider(if (model.state.value.preferences.provider == ModelProvider.GEMINI) ModelProvider.OPENAI else ModelProvider.GEMINI)
        assertEquals("", model.state.value.apiKey)
        assertFalse(model.state.value.cloudConsent)
        assertEquals(ConnectionCheckPhase.IDLE, model.state.value.connectionCheck.phase)
        assertEquals("", model.state.value.preferences.fallback)
    }

    @Test fun aNewViewModelCannotRestoreKeyOrCloudConsentFromPreferences() = onMain {
        AppState.update { it.copy(running = false) }
        val application = ApplicationProvider.getApplicationContext<Application>()
        val model = AssistantViewModel(application)
        model.key("fake-test-key"); model.consent(true)
        model.preferences { it.copy(fallback = "backup-model") } // Writes only non-secret settings.
        val recreated = AssistantViewModel(application)
        assertEquals("", recreated.state.value.apiKey)
        assertFalse(recreated.state.value.cloudConsent)
        val stored = application.getSharedPreferences("assistant_preferences", 0).all
        assertFalse(stored.values.any { it.toString().contains("fake-test-key") })
        model.key(""); model.consent(false)
        model.preferences { it.copy(fallback = "") }
    }

    @Test fun editsAndExplicitCancelClearAnOldLocalTestResult() = onMain {
        AppState.update { it.copy(running = false) }
        val model = AssistantViewModel(ApplicationProvider.getApplicationContext<Application>())
        model.checkConnection()
        assertEquals(ConnectionCheckPhase.FAILED, model.state.value.connectionCheck.phase)
        model.key("fake-test-key")
        assertEquals(ConnectionCheckPhase.IDLE, model.state.value.connectionCheck.phase)
        model.cancelConnectionCheck()
        assertEquals(ConnectionCheckPhase.CANCELLED, model.state.value.connectionCheck.phase)
        model.preferences { it.copy(model = "other-model") }
        assertEquals(ConnectionCheckPhase.IDLE, model.state.value.connectionCheck.phase)
        model.key("")
    }
    @Test fun apiAndOutputBudgetEditsInvalidateConnectionResultsAndRemainNonSecretPreferences() = onMain {
        AppState.update { it.copy(running = false) }
        val app = ApplicationProvider.getApplicationContext<Application>()
        val model = AssistantViewModel(app)
        val previous = model.state.value.preferences
        model.checkConnection() // No consent: synchronous local failure, never a network call.
        assertEquals(ConnectionCheckPhase.FAILED, model.state.value.connectionCheck.phase)
        model.preferences { it.copy(openAiApi = if (it.openAiApi == OpenAiApi.RESPONSES) OpenAiApi.CHAT_COMPLETIONS else OpenAiApi.RESPONSES) }
        assertEquals(ConnectionCheckPhase.IDLE, model.state.value.connectionCheck.phase)
        model.checkConnection()
        model.preferences { it.copy(maxOutputTokens = "8192") }
        assertEquals(ConnectionCheckPhase.IDLE, model.state.value.connectionCheck.phase)
        val recreated = AssistantViewModel(app)
        assertEquals(model.state.value.preferences.openAiApi, recreated.state.value.preferences.openAiApi)
        assertEquals("8192", recreated.state.value.preferences.maxOutputTokens)
        assertEquals("", recreated.state.value.apiKey)
        model.preferences { previous }
    }

}
