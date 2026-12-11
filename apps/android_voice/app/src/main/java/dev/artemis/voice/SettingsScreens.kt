package dev.artemis.voice

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

@Composable internal fun SettingsScreen(ui: AssistantUiState, task: AssistantState, speaker: SpeakerState, model: AssistantViewModel,
    onAccess: () -> Unit, onNotifications: () -> Unit, onApps: () -> Unit) {
    val pages = rememberSaveableStateHolder()
    pages.SaveableStateProvider(ui.settingsPage?.name ?: "index") {
        LazyColumn(Modifier.widthIn(max = SpaceWidth.reading).fillMaxSize(), contentPadding = PaddingValues(top = Space.lg, bottom = Space.section),
            verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            if (task.running) item("locked") { Information(stringResource(R.string.settings_locked)) }
            if (ui.settingsPage == null) {
                item("intro") { Text(stringResource(R.string.settings_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item("sections") { Column {
                    SettingLink(stringResource(R.string.reasoning_settings), stringResource(R.string.reasoning_summary, ui.preferences.provider.displayName()), Icons.Default.Create) { model.settingsPage(SettingsPage.REASONING) }
                    HorizontalDivider()
                    SettingLink(stringResource(R.string.device_settings), stringResource(R.string.device_summary), Icons.Default.Settings) { model.settingsPage(SettingsPage.DEVICE) }
                    HorizontalDivider()
                    SettingLink(stringResource(R.string.vision_title), stringResource(R.string.vision_summary), Icons.Default.Info) { model.settingsPage(SettingsPage.VISION) }
                    HorizontalDivider()
                    SettingLink(stringResource(R.string.local_preferences), stringResource(R.string.preferences_summary), Icons.Default.Home) { model.settingsPage(SettingsPage.PREFERENCES) }
                    HorizontalDivider()
                    SettingLink(stringResource(R.string.capability_limits), stringResource(R.string.limits_summary), Icons.Default.Info) { model.settingsPage(SettingsPage.LIMITS) }
                } }
                item("privacy") { Information(stringResource(R.string.settings_privacy)) }
            } else {
                item("page") { Column(verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                    when (ui.settingsPage) {
                        SettingsPage.REASONING -> ReasoningSettings(ui, !task.running, model)
                        SettingsPage.DEVICE -> DeviceSettings(ui, task, onAccess, onNotifications, onApps)
                        SettingsPage.VISION -> VisionSettings(ui, !task.running, model)
                        SettingsPage.PREFERENCES -> LocalSettings(ui, !task.running, speaker, model)
                        SettingsPage.LIMITS -> {
                            Text(stringResource(R.string.capability_body), style = MaterialTheme.typography.bodyLarge)
                            Information(stringResource(R.string.experimental_notice))
                        }
                    }
                } }
            }
        }
    }
}

internal object SpaceWidth { val reading = androidx.compose.ui.unit.Dp(760f) }
@Composable internal fun ModelProvider.displayName(): String = stringResource(when (this) {
    ModelProvider.OPENAI -> R.string.provider_openai; ModelProvider.GEMINI -> R.string.provider_gemini; ModelProvider.ANTHROPIC -> R.string.provider_anthropic
})

@Composable private fun ReasoningSettings(ui: AssistantUiState, enabled: Boolean, model: AssistantViewModel) {
    val prefs = ui.preferences
    var showKey by remember(prefs.provider) { mutableStateOf(false) }
    val modelValid = UiPolicy.validModel(prefs.model, prefs.provider.name)
    val fallbackValid = UiPolicy.validModel(prefs.fallback, prefs.provider.name, optional = true)
    val budgetValid = UiPolicy.validBudget(prefs.turnBudget)
    val outputValid = UiPolicy.validOutputBudget(prefs.maxOutputTokens)
    Text(stringResource(R.string.reasoning_intro), style = MaterialTheme.typography.bodyLarge)
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        SectionHeading(R.string.session_consent_title)
        Text(stringResource(R.string.consent_provider, prefs.provider.displayName()), style = MaterialTheme.typography.bodyMedium)
        CheckRow(stringResource(R.string.cloud_consent), ui.cloudConsent, enabled, model::consent)
        Text(stringResource(R.string.consent_not_saved), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(Modifier.selectableGroup()) {
        SectionHeading(R.string.provider_title)
        ModelProvider.entries.forEach { provider -> ChoiceRow(provider.displayName(), selected = prefs.provider == provider, enabled = enabled) { model.provider(provider) } }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        OutlinedTextField(ui.apiKey, model::key, label = { Text(stringResource(R.string.api_key)) }, singleLine = true, enabled = enabled,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = ui.cloudConsent && ui.apiKey.isBlank(),
            supportingText = { Text(stringResource(if (ui.cloudConsent && ui.apiKey.isBlank()) R.string.key_required_inline else R.string.key_not_saved)) },
            trailingIcon = { TextButton(onClick = { showKey = !showKey }, enabled = enabled) { Text(stringResource(if (showKey) R.string.hide_key else R.string.show_key)) } },
            modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.key_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(prefs.model, { value -> model.preferences { it.copy(model = value.take(120)) } }, label = { Text(stringResource(R.string.model)) }, singleLine = true, enabled = enabled,
            isError = !modelValid, supportingText = { Text(stringResource(if (modelValid) R.string.model_hint else R.string.invalid_model_inline)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(prefs.fallback, { value -> model.preferences { it.copy(fallback = value.take(120)) } }, label = { Text(stringResource(R.string.fallback)) }, singleLine = true, enabled = enabled,
            isError = !fallbackValid, supportingText = { Text(stringResource(if (fallbackValid) R.string.fallback_hint else R.string.invalid_model_inline)) }, modifier = Modifier.fillMaxWidth())
    }
    if (prefs.provider == ModelProvider.OPENAI) Column(Modifier.selectableGroup()) {
        SectionHeading(R.string.openai_api_title)
        Text(stringResource(R.string.openai_api_hint), style = MaterialTheme.typography.bodySmall)
        OpenAiApi.entries.forEach { api -> ChoiceRow(stringResource(if (api == OpenAiApi.RESPONSES) R.string.openai_responses else R.string.openai_chat),
            selected = prefs.openAiApi == api, enabled = enabled) { model.preferences { it.copy(openAiApi = api) } } }
    }
    OutlinedTextField(prefs.maxOutputTokens, { value -> model.preferences { it.copy(maxOutputTokens = value.take(6)) } },
        label = { Text(stringResource(R.string.output_tokens)) }, singleLine = true, enabled = enabled, isError = !outputValid,
        supportingText = { Text(stringResource(if (outputValid) R.string.output_tokens_hint else R.string.invalid_output_tokens)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        SectionHeading(R.string.connection_check_title)
        Text(stringResource(R.string.connection_check_disclosure), style = MaterialTheme.typography.bodyMedium)
        val checking = ui.connectionCheck.phase == ConnectionCheckPhase.CHECKING
        val canCheck = enabled && ui.cloudConsent && ui.apiKey.isNotBlank() && !checking
        OutlinedButton(onClick = { model.checkConnection() }, enabled = canCheck && modelValid && outputValid) { Text(stringResource(R.string.test_primary_model)) }
        if (prefs.fallback.isNotBlank()) OutlinedButton(onClick = { model.checkConnection(fallback = true) }, enabled = canCheck && fallbackValid && outputValid) { Text(stringResource(R.string.test_fallback_model)) }
        when (ui.connectionCheck.phase) {
            ConnectionCheckPhase.CHECKING -> {
                LoadingState(stringResource(R.string.connection_check_running, ui.connectionCheck.model))
                TextButton(onClick = model::cancelConnectionCheck) { Text(stringResource(R.string.cancel_connection_check)) }
            }
            ConnectionCheckPhase.SUCCEEDED -> Information(stringResource(R.string.connection_check_success, ui.connectionCheck.model))
            ConnectionCheckPhase.FAILED -> Information(ui.connectionCheck.message, error = true)
            ConnectionCheckPhase.CANCELLED -> Text(stringResource(R.string.connection_check_cancelled))
            ConnectionCheckPhase.IDLE -> Unit
        }
    }
    Column(Modifier.selectableGroup()) {
        SectionHeading(R.string.execution_profile)
        RunProfile.entries.forEach { profile -> ChoiceRow(stringResource(if (profile == RunProfile.FLASH) R.string.profile_flash_title else R.string.profile_pro_title),
            stringResource(if (profile == RunProfile.FLASH) R.string.profile_flash_detail else R.string.profile_pro_detail), prefs.profile == profile, enabled) { model.preferences { it.copy(profile = profile) } } }
    }
    OutlinedTextField(prefs.turnBudget, { value -> model.preferences { it.copy(turnBudget = value.take(6)) } }, label = { Text(stringResource(R.string.budget)) }, singleLine = true, enabled = enabled,
        isError = !budgetValid, supportingText = { Text(stringResource(if (budgetValid) R.string.budget_hint else R.string.invalid_budget)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    FilledTonalButton(onClick = { model.navigate(Destination.ASSISTANT) }) { Text(stringResource(R.string.return_to_instruction)) }
}

@Composable private fun DeviceSettings(ui: AssistantUiState, task: AssistantState, onAccess: () -> Unit, onNotifications: () -> Unit, onApps: () -> Unit) {
    Text(stringResource(R.string.device_intro), style = MaterialTheme.typography.bodyLarge)
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        SectionHeading(R.string.access_title)
        Text(stringResource(if (task.connected) R.string.access_ready else R.string.access_not_ready))
        OutlinedButton(onClick = onAccess, enabled = !task.running) { Text(stringResource(R.string.review_access)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        SectionHeading(R.string.notification_settings)
        Text(stringResource(R.string.notifications_explanation))
        OutlinedButton(onClick = onNotifications, enabled = !task.running) { Text(stringResource(R.string.open_notification_settings)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        SectionHeading(R.string.allowed_apps)
        if (ui.preferences.allowedPackages.isEmpty()) Information(stringResource(R.string.no_apps_selected), error = true)
        else ui.preferences.allowedPackages.sorted().forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        FilledTonalButton(onClick = onApps, enabled = !task.running) { Text(stringResource(R.string.choose_apps)) }
        Text(stringResource(R.string.app_picker_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Information(stringResource(R.string.permissions_timing))
}

@Composable private fun VisionSettings(ui: AssistantUiState, enabled: Boolean, model: AssistantViewModel) {
    val vision = ui.preferences.vision
    Text(stringResource(R.string.vision_privacy), style = MaterialTheme.typography.bodyLarge)
    SwitchRow(stringResource(R.string.capture_title), stringResource(R.string.capture_detail), vision.enabled, enabled) { checked ->
        model.preferences { it.copy(vision = VisionOptions(enabled = checked, script = vision.script)) }
    }
    HorizontalDivider()
    SwitchRow(stringResource(R.string.ocr_title), stringResource(R.string.ocr_detail), vision.ocr, enabled && vision.enabled) { checked -> model.preferences { it.copy(vision = vision.copy(ocr = checked)) } }
    if (!vision.enabled) Information(stringResource(R.string.enable_capture_first))
    if (vision.ocr) Column(Modifier.selectableGroup()) {
        SectionHeading(R.string.ocr_language)
        OcrScript.entries.forEach { script -> ChoiceRow(stringResource(when (script) { OcrScript.LATIN -> R.string.latin_script; OcrScript.DEVANAGARI -> R.string.devanagari_script; OcrScript.GUJARATI -> R.string.gujarati_script }),
            selected = vision.script == script, enabled = enabled) { model.preferences { it.copy(vision = vision.copy(script = script)) } } }
    }
    HorizontalDivider()
    SwitchRow(stringResource(R.string.share_images_title), stringResource(R.string.share_images_detail), vision.shareWithModel, enabled && vision.enabled) { checked -> model.preferences { it.copy(vision = vision.copy(shareWithModel = checked)) } }
    Information(stringResource(R.string.vision_limits))
}

@Composable private fun LocalSettings(ui: AssistantUiState, enabled: Boolean, speaker: SpeakerState, model: AssistantViewModel) {
    val prefs = ui.preferences
    Text(stringResource(R.string.preferences_intro), style = MaterialTheme.typography.bodyLarge)
    SwitchRow(stringResource(R.string.history_setting_title), stringResource(R.string.history_setting_detail), prefs.keepHistory, enabled) { checked -> model.preferences { it.copy(keepHistory = checked) } }
    HorizontalDivider()
    SwitchRow(stringResource(R.string.tts_setting_title), speaker.status, prefs.readAloud, enabled && speaker.ready) { checked -> model.preferences { it.copy(readAloud = checked) } }
    HorizontalDivider()
    SwitchRow(stringResource(R.string.dynamic_colors), stringResource(R.string.dynamic_color_detail), prefs.dynamicColor, enabled) { checked -> model.preferences { it.copy(dynamicColor = checked) } }
}
