package dev.artemis.voice

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.text.Collator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Destination { ASSISTANT, TASK, HISTORY, SETTINGS }
enum class SettingsPage { REASONING, DEVICE, VISION, PREFERENCES, LIMITS }
data class UserPreferences(
    val provider: ModelProvider = ModelProvider.OPENAI,
    val model: String = "gpt-4o-mini",
    val fallback: String = "",
    val openAiApi: OpenAiApi = OpenAiApi.CHAT_COMPLETIONS,
    val maxOutputTokens: String = "4096",
    val allowedPackages: Set<String> = setOf("com.android.settings"),
    val profile: RunProfile = RunProfile.FLASH,
    val turnBudget: String = "0",
    val keepHistory: Boolean = false,
    val readAloud: Boolean = false,
    val dynamicColor: Boolean = false,
    val vision: VisionOptions = VisionOptions(),
)
data class AppChoice(val label: String, val packageName: String)
data class AssistantUiState(
    val destination: Destination = Destination.ASSISTANT,
    val draft: String = "",
    val apiKey: String = "",
    val cloudConsent: Boolean = false,
    val preferences: UserPreferences = UserPreferences(),
    val notice: String? = null,
    val sessions: List<SessionSummary> = emptyList(),
    val historyLoading: Boolean = false,
    val selectedSession: SessionSummary? = null,
    val savedEvents: List<StepEvent> = emptyList(),
    val installedApps: List<AppChoice> = emptyList(),
    val appsLoading: Boolean = false,
    val settingsPage: SettingsPage? = null,
    val guidanceDraft: String = "",
    val appQuery: String = "",
    val historyQuery: String = "",
    val appsError: Boolean = false,
    val historyError: Boolean = false,
    val eventsLoading: Boolean = false,
    val eventsError: Boolean = false,
    val microphoneDenied: Boolean = false,
    val notificationsDenied: Boolean = false,
    val connectionCheck: ConnectionCheck = ConnectionCheck(),
) {
    override fun toString(): String = "AssistantUiState(destination=$destination, key=<redacted>, historyItems=${sessions.size})"
}

/** Configuration survives rotation in memory; provider keys/consent/transcripts are never persisted. */
class AssistantViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val prefs = context.getSharedPreferences("assistant_preferences", 0)
    private val store = HistoryStore.get(context)
    private val mutable = MutableStateFlow(AssistantUiState(preferences = loadPreferences()))
    val state = mutable.asStateFlow()
    private var exportId: String? = null
    private var appsRevision = 0
    private var historyRevision = 0
    private var eventsRevision = 0
    private var connectionJob: Job? = null
    private var connectionRevision = 0
    private fun invalidateConnection() {
        connectionRevision++
        connectionJob?.cancel()
        mutable.update { it.copy(connectionCheck = ConnectionCheck()) }
    }
    fun cancelConnectionCheck() {
        invalidateConnection()
        mutable.update { it.copy(connectionCheck = ConnectionCheck(ConnectionCheckPhase.CANCELLED)) }
    }
    fun checkConnection(fallback: Boolean = false) {
        if (AppState.flow.value.running) { notify(R.string.settings_locked); return }
        invalidateConnection()
        val revision = connectionRevision
        val ui = mutable.value
        try {
            require(ui.cloudConsent) { context.getString(R.string.cloud_consent_needed) }
            val model = if (fallback) ui.preferences.fallback.trim() else ui.preferences.model.trim()
            val settings = ModelSettings(ui.preferences.provider, ui.apiKey.trim(), model, openAiApi = ui.preferences.openAiApi,
                maxOutputTokens = ui.preferences.maxOutputTokens.toIntOrNull() ?: throw IllegalArgumentException(context.getString(R.string.invalid_output_tokens)))
            mutable.update { it.copy(connectionCheck = ConnectionCheck(ConnectionCheckPhase.CHECKING, model)) }
            connectionJob = viewModelScope.launch {
                try {
                    val info = LlmClient.checkConnection(settings)
                    if (revision == connectionRevision) mutable.update { it.copy(connectionCheck = ConnectionCheck(ConnectionCheckPhase.SUCCEEDED, info.model)) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    val safe = if (error is LlmFailure) error.message.orEmpty() else context.getString(R.string.connection_check_failed)
                    if (revision == connectionRevision) mutable.update { it.copy(connectionCheck = ConnectionCheck(ConnectionCheckPhase.FAILED, model, safe)) }
                }
            }
        } catch (error: IllegalArgumentException) {
            mutable.update { it.copy(connectionCheck = ConnectionCheck(ConnectionCheckPhase.FAILED, message = error.message ?: context.getString(R.string.connection_check_failed))) }
        }
    }

    private fun loadPreferences(): UserPreferences = runCatching {
        val vision = prefs.getBoolean("vision", false)
        UserPreferences(
            provider = ModelProvider.valueOf(prefs.getString("provider", "OPENAI")!!),
            model = prefs.getString("model", "gpt-4o-mini")!!,
            fallback = prefs.getString("fallback", "")!!,
            openAiApi = runCatching { OpenAiApi.valueOf(prefs.getString("openai_api", "CHAT_COMPLETIONS")!!) }.getOrDefault(OpenAiApi.CHAT_COMPLETIONS),
            maxOutputTokens = prefs.getString("output_tokens", "4096")!!,
            allowedPackages = prefs.getStringSet("allowed", setOf("com.android.settings"))!!.toSet(),
            profile = RunProfile.valueOf(prefs.getString("profile", "FLASH")!!),
            turnBudget = prefs.getString("budget", "0")!!,
            keepHistory = prefs.getBoolean("history", false),
            readAloud = prefs.getBoolean("read_aloud", false),
            dynamicColor = prefs.getBoolean("dynamic_color", false),
            vision = VisionOptions(vision, vision && prefs.getBoolean("ocr", false), vision && prefs.getBoolean("image_upload", false),
                OcrScript.valueOf(prefs.getString("ocr_script", "LATIN")!!)),
        )
    }.getOrDefault(UserPreferences())

    fun preferences(change: (UserPreferences) -> UserPreferences) {
        if (AppState.flow.value.running) { notify(R.string.settings_locked); return }
        val before = mutable.value.preferences
        val next = change(before)
        if (next.provider != before.provider || next.model != before.model || next.fallback != before.fallback || next.openAiApi != before.openAiApi || next.maxOutputTokens != before.maxOutputTokens) invalidateConnection()
        mutable.update { it.copy(preferences = next) }
        prefs.edit().putString("provider", next.provider.name).putString("model", next.model)
            .putString("openai_api", next.openAiApi.name).putString("output_tokens", next.maxOutputTokens)
            .putString("fallback", next.fallback).putStringSet("allowed", next.allowedPackages)
            .putString("profile", next.profile.name).putString("budget", next.turnBudget)
            .putBoolean("history", next.keepHistory).putBoolean("read_aloud", next.readAloud)
            .putBoolean("dynamic_color", next.dynamicColor).putBoolean("vision", next.vision.enabled)
            .putBoolean("ocr", next.vision.ocr).putBoolean("image_upload", next.vision.shareWithModel)
            .putString("ocr_script", next.vision.script.name).apply()
    }
    fun provider(provider: ModelProvider) {
        if (provider == mutable.value.preferences.provider || AppState.flow.value.running) return
        invalidateConnection()
        mutable.update { it.copy(apiKey = "", cloudConsent = false) }
        notify(R.string.provider_changed)
        preferences { it.copy(provider = provider, fallback = "", model = when (provider) {
            ModelProvider.OPENAI -> "gpt-4o-mini"
            ModelProvider.GEMINI -> "gemini-2.5-flash"
            ModelProvider.ANTHROPIC -> "claude-sonnet-4-5"
        }) }
    }
    fun draft(value: String) { mutable.update { it.copy(draft = value.take(1000)) } }
    fun key(value: String) { if (!AppState.flow.value.running) { invalidateConnection(); mutable.update { it.copy(apiKey = value.take(4096)) } } }
    fun consent(value: Boolean) { if (!AppState.flow.value.running) { invalidateConnection(); mutable.update { it.copy(cloudConsent = value) } } }
    fun navigate(destination: Destination) { mutable.update { it.copy(destination = destination) }; if (destination == Destination.HISTORY) loadHistory() }
    fun settingsPage(page: SettingsPage?) { mutable.update { it.copy(destination = Destination.SETTINGS, settingsPage = page) } }
    fun guidance(value: String) { mutable.update { it.copy(guidanceDraft = value.take(1000)) } }
    fun appQuery(value: String) { mutable.update { it.copy(appQuery = value.take(100)) } }
    fun historyQuery(value: String) { mutable.update { it.copy(historyQuery = value.take(100)) } }
    fun microphoneResult(granted: Boolean) { mutable.update { it.copy(microphoneDenied = !granted) } }
    fun notificationsResult(granted: Boolean) { mutable.update { it.copy(notificationsDenied = !granted) } }
    fun clearNotice() { mutable.update { it.copy(notice = null) } }
    fun notice(text: String) { mutable.update { it.copy(notice = text) } }
    private fun notify(resource: Int) = notice(context.getString(resource))

    fun runInstruction(): RequiredAccess {
        if (mutable.value.connectionCheck.phase == ConnectionCheckPhase.CHECKING) cancelConnectionCheck()
        val ui = mutable.value
        try {
            require(ui.draft.isNotBlank()) { context.getString(R.string.enter_instruction) }
            if (AppState.flow.value.running) { navigate(Destination.TASK); return RequiredAccess.READY }
            if (TaskPreflight.isIndependentLocal(ui.draft)) {
                val answer = LocalCommands.execute(context, ui.draft) ?: error(context.getString(R.string.local_unavailable))
                AppState.update { it.copy(goal = ui.draft, status = answer, answer = answer, phase = RunPhase.COMPLETED,
                    plan = emptyList(), events = emptyList(), approval = null, paused = false, startedAt = android.os.SystemClock.elapsedRealtime(), lastLlmCall = null) }
                navigate(Destination.TASK)
                return RequiredAccess.READY
            }
            val granted = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager.getNotificationChannel("task_controls")
            val access = TaskPreflight.next(ui.draft, ui.cloudConsent, ui.apiKey.isNotBlank(), AppState.flow.value.connected,
                granted && manager.areNotificationsEnabled() && channel != null && channel.importance != NotificationManager.IMPORTANCE_NONE)
            when (access) {
                RequiredAccess.CLOUD_CONSENT -> { settingsPage(SettingsPage.REASONING); notify(R.string.cloud_consent_needed) }
                RequiredAccess.MODEL_KEY -> { settingsPage(SettingsPage.REASONING); notify(R.string.provider_needed) }
                RequiredAccess.READY -> {
                    val settings = ui.preferences
                    val localNavigation = ui.draft.trim().lowercase() in setOf("home", "go home", "back", "go back")
                    if (!localNavigation && (!UiPolicy.validModel(settings.model, settings.provider.name) ||
                        !UiPolicy.validModel(settings.fallback, settings.provider.name, optional = true) || !UiPolicy.validBudget(settings.turnBudget) || !UiPolicy.validOutputBudget(settings.maxOutputTokens))) {
                        settingsPage(SettingsPage.REASONING)
                        error(context.getString(R.string.fix_model_fields))
                    }
                    val turns = if (localNavigation) 0 else settings.turnBudget.toIntOrNull() ?: error(context.getString(R.string.invalid_budget))
                    require(turns >= 0) { context.getString(R.string.invalid_budget) }
                    AssistantService.instance?.startTask(ui.draft, ui.apiKey.trim(), settings.model.trim(), settings.allowedPackages.joinToString(","), ui.cloudConsent,
                        settings.provider, settings.profile, turns, settings.keepHistory, settings.fallback.trim(), settings.vision, settings.openAiApi, settings.maxOutputTokens.toIntOrNull() ?: 4096)
                        ?: error(context.getString(R.string.accessibility_disconnected))
                    mutable.update { it.copy(guidanceDraft = "") }
                    navigate(Destination.TASK)
                }
                else -> Unit
            }
            return access
        } catch (error: Exception) { notice(error.message ?: context.getString(R.string.start_failed)); return RequiredAccess.READY }
    }

    fun toggleApp(packageName: String) {
        val previous = mutable.value.preferences.allowedPackages
        val next = if (packageName in previous) previous - packageName else previous + packageName
        if (next.size > 10) { notify(R.string.app_limit); return }
        preferences { it.copy(allowedPackages = next) }
    }
    fun loadApps() {
        val revision = ++appsRevision
        mutable.update { it.copy(appsLoading = true, appsError = false) }
        viewModelScope.launch {
            try {
                val apps = withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    val found = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                        .map { AppChoice(it.loadLabel(context.packageManager).toString(), it.activityInfo.packageName) }.toMutableList()
                    if (found.none { it.packageName == "com.android.settings" }) found += AppChoice(context.getString(R.string.system_settings), "com.android.settings")
                    val collator = Collator.getInstance()
                    found.distinctBy { it.packageName }.filter {
                        runCatching { ActionPolicy.packages(it.packageName, context.packageName) }.isSuccess
                    }.sortedWith { first, second -> collator.compare(first.label, second.label) }
                }
                if (revision == appsRevision) mutable.update { it.copy(installedApps = apps) }
            } catch (error: Exception) { if (error is CancellationException) throw error; if (revision == appsRevision) mutable.update { it.copy(appsError = true) } }
            finally { if (revision == appsRevision) mutable.update { it.copy(appsLoading = false) } }
        }
    }
    fun loadHistory() {
        val revision = ++historyRevision
        viewModelScope.launch {
            mutable.update { it.copy(historyLoading = true, historyError = false) }
            try { val sessions = store.recent(); if (revision == historyRevision) mutable.update { it.copy(sessions = sessions) } }
            catch (error: Exception) { if (error is CancellationException) throw error; if (revision == historyRevision) mutable.update { it.copy(historyError = true) } }
            finally { if (revision == historyRevision) mutable.update { it.copy(historyLoading = false) } }
        }
    }
    fun selectSession(session: SessionSummary?) {
        val revision = ++eventsRevision
        mutable.update { it.copy(selectedSession = session, savedEvents = emptyList(), eventsLoading = session != null, eventsError = false) }
        if (session != null) viewModelScope.launch {
            try { val events = store.events(session.id); mutable.update { if (revision == eventsRevision) it.copy(savedEvents = events) else it } }
            catch (error: Exception) { if (error is CancellationException) throw error; if (revision == eventsRevision) mutable.update { it.copy(eventsError = true) } }
            finally { if (revision == eventsRevision) mutable.update { it.copy(eventsLoading = false) } }
        }
    }
    fun prepareExport(id: String): String { exportId = id; return "artemis-$id.json" }
    fun export(uri: Uri?) {
        val id = exportId; exportId = null
        if (uri == null || id == null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("No destination stream")
                    output.use { store.export(id, it) }
                }
                notify(R.string.export_done)
            } catch (error: Exception) { if (error is CancellationException) throw error; notify(R.string.export_failed) }
        }
    }
    fun deleteHistory() {
        if (AppState.flow.value.running) { notify(R.string.settings_locked); return }
        viewModelScope.launch {
            try { store.deleteAll(); historyRevision++; eventsRevision++; mutable.update { it.copy(sessions = emptyList(), selectedSession = null, savedEvents = emptyList(), historyLoading = false, eventsLoading = false, historyError = false, eventsError = false) }; notify(R.string.history_deleted) }
            catch (error: Exception) { if (error is CancellationException) throw error; notify(R.string.history_failed) }
        }
    }
    override fun onCleared() { invalidateConnection(); mutable.update { it.copy(apiKey = "", draft = "", guidanceDraft = "", cloudConsent = false) }; super.onCleared() }
}
