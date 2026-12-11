package dev.artemis.voice

import android.Manifest
import android.annotation.SuppressLint
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val service = AssistantService.instance ?: return
        when (intent.action) {
            AssistantService.APPROVE -> service.approve(intent.getStringExtra("token").orEmpty())
            AssistantService.STOP -> service.stopTask()
        }
    }
}

/** Single-device, user-started session. No ADB, shell server, or background microphone. */
class AssistantService : AccessibilityService() {
    companion object {
        const val APPROVE = "dev.artemis.voice.APPROVE"
        const val STOP = "dev.artemis.voice.STOP"
        private const val CHANNEL = "task_controls"
        private const val NOTIFICATION_ID = 20
        var instance: AssistantService? = null
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var task: Job? = null
    private var control = RunControl()
    private var lastTargetPackage = ""
    private var runAllowed = emptySet<String>()
    private var approvalToken: String? = null
    private var approval: CompletableDeferred<Unit>? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.task_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        AppState.update { it.copy(connected = true, status = "Ready. Try “battery level” offline.") }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = stopTask()

    override fun onDestroy() {
        stopTask()
        scope.cancel()
        instance = null
        AppState.update { it.copy(connected = false, running = false, approval = null, status = "Accessibility disconnected.") }
        super.onDestroy()
    }

    fun stopTask() {
        task?.cancel()
        approval?.cancel()
        approval = null
        approvalToken = null
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        AppState.update { it.copy(approval = null, status = if (it.running) "Stopping…" else "Stopped.") }
    }

    fun pauseTask() {
        if (task?.isActive != true) return
        control.pause()
        AppState.update { it.copy(paused = true, phase = RunPhase.PAUSED, status = "Paused at the next safe boundary. A dispatched stroke may finish.") }
    }
    fun resumeTask() {
        control.resume()
        AppState.update { it.copy(paused = false, status = "Resuming with a fresh permission/target check…") }
    }
    fun guide(text: String) {
        check(task?.isActive == true) { "No active task." }
        control.guide(text)
        // Release an obsolete approval; the engine checks the revision and discards the old action.
        approval?.complete(Unit)
    }
    fun approveFromApp() {
        val token = approvalToken ?: return
        if (lastTargetPackage in runAllowed) {
            val intent = packageManager.getLaunchIntentForPackage(lastTargetPackage)
            if (intent != null) startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        approve(token)
    }

    fun approve(token: String) {
        if (token.isNotBlank() && token == approvalToken) approval?.complete(Unit)
    }

    fun startTask(
        instruction: String, apiKey: String, model: String, packages: String, consent: Boolean,
        provider: ModelProvider = ModelProvider.OPENAI, profile: RunProfile = RunProfile.FLASH,
        maxTurns: Int = 0, keepHistory: Boolean = false, fallbackModel: String = "", vision: VisionOptions = VisionOptions(),
        openAiApi: OpenAiApi = OpenAiApi.CHAT_COMPLETIONS, maxOutputTokens: Int = 4096,
    ) {
        if (task?.isCompleted == false) return
        control = RunControl()
        lastTargetPackage = ""
        runAllowed = emptySet()
        task = scope.launch {
            var journal: RunJournal = VolatileJournal
            var terminalMessage = "Interrupted before completion."
            AppState.update { it.copy(running = true, status = "Starting…", approval = null, answer = null, phase = RunPhase.PREFLIGHT, paused = false,
                goal = instruction, profile = profile, plan = emptyList(), events = emptyList(), startedAt = android.os.SystemClock.elapsedRealtime(), lastLlmCall = null) }
            try {
                require(instruction.isNotBlank() && instruction.length <= 1000) { "Use an instruction of 1–1000 characters." }
                ensureInteractive()
                val local = runLocal(instruction)
                if (local != null) {
                    complete(local)
                } else {
                    require(consent) { "Review and enable cloud observation consent first." }
                    val settings = ModelSettings(provider, apiKey, model, fallbackModel, openAiApi, maxOutputTokens)
                    val allowed = ActionPolicy.packages(packages, packageName)
                    runAllowed = allowed
                    require(canNotify()) { "Enable app notifications and the task-control channel first." }
                    if (keepHistory) journal = HistoryStore.get(this@AssistantService).start(instruction, profile)
                    postNotification("Preparing an AI task. You can stop at any time.")
                    val outcome = AgentEngine(
                        model = OnlineModelGateway(settings, allowed, onCall = { info -> AppState.update { it.copy(lastLlmCall = info) } }),
                        device = AndroidDevice(this@AssistantService, allowed, control, if (vision.enabled) ScreenVision(this@AssistantService, vision) else null),
                        approval = ApprovalGate { awaitApproval(it) },
                        journal = journal, allowed = allowed, options = EngineOptions(profile, maxTurns),
                        onPhase = { phase, message -> AppState.update { if (it.paused) it else it.copy(status = message, phase = phase) } },
                        onEvent = { event -> AppState.update { state -> state.copy(
                            events = (state.events + event).takeLast(100),
                            plan = if (event.kind == "plan") event.message.lines() else state.plan,
                        ) } },
                        control = control,
                    ).run(instruction)
                    terminalMessage = outcome.message
                    complete((if (outcome.succeeded) "Checker passed: " else "Not verified: ") + outcome.message)
                }
            } catch (_: TimeoutCancellationException) {
                terminalMessage = "Approval timed out. No further actions will run."
                AppState.update { it.copy(status = terminalMessage, phase = RunPhase.FAILED) }
            } catch (cancelled: CancellationException) {
                terminalMessage = "Stopped. A gesture already dispatched to Android may finish; no later action will run."
                AppState.update { it.copy(status = terminalMessage, phase = RunPhase.CANCELLED) }
                throw cancelled
            } catch (error: Exception) {
                terminalMessage = error.message ?: "Task failed."
                AppState.update { it.copy(status = terminalMessage, phase = RunPhase.FAILED) }
            } finally {
                // Commit interruption/failure even when the parent job is cancelled. Completed DB rows
                // are immutable: a successful engine finish cannot be overwritten by cleanup.
                withContext(NonCancellable) {
                    runCatching { journal.finish(RunOutcome(false, terminalMessage, 0)) }
                }
                approval = null
                approvalToken = null
                getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                AppState.update { it.copy(running = false, approval = null, paused = false) }
            }
        }
    }

    private fun complete(answer: String) {
        AppState.update { it.copy(status = answer, answer = answer, phase = it.phase ?: RunPhase.COMPLETED) }
    }

    internal fun ensureInteractive() {
        check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
            getSystemService(PowerManager::class.java).isInteractive) { "Unlock the phone and keep its screen on." }
    }

    private fun runLocal(instruction: String): String? {
        LocalCommands.execute(this, instruction)?.let { return it }
        return when (instruction.trim().lowercase()) {
            "home", "go home" -> {
                check(performGlobalAction(GLOBAL_ACTION_HOME)) { "Home action failed." }
                "Opened Home."
            }
            "back", "go back" -> {
                check(performGlobalAction(GLOBAL_ACTION_BACK)) { "Back action failed." }
                "Went back."
            }
            else -> null
        }
    }

    internal fun ensureTaskControls() {
        check(canNotify()) { "Task notifications were disabled. Stopped before the next action." }
    }

    private fun canNotify(): Boolean {
        val granted = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val channel = getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)
        return granted && getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            channel?.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun nodeFingerprint(node: AccessibilityNodeInfo): String {
        val bounds = Rect().also(node::getBoundsInScreen)
        // Never put current editable values in a prompt or locator.
        return listOf(
            node.viewIdResourceName.orEmpty(), node.className?.toString().orEmpty(),
            if (node.isEditable) "" else node.text?.toString().orEmpty(),
            if (node.isEditable) "" else node.contentDescription?.toString().orEmpty(),
            bounds.flattenToString(),
        ).joinToString("\u001f")
    }

    private fun label(node: AccessibilityNodeInfo): String = sequenceOf(
        if (node.isEditable) null else node.contentDescription?.toString(),
        if (node.isEditable) null else node.text?.toString(),
        node.viewIdResourceName, node.className?.toString(),
    ).firstOrNull { !it.isNullOrBlank() }?.take(160) ?: "Unlabelled control"

    internal fun observe(allowed: Set<String>): Observation {
        val root = rootInActiveWindow
        val targetPackage = root?.packageName?.toString().orEmpty()
        // The assistant's own UI (including API key), system UI, and unapproved apps stay local.
        if (root == null || targetPackage == packageName || targetPackage !in allowed) {
            return Observation(packageName = "", elements = emptyList())
        }
        val elements = mutableListOf<Element>()
        var visited = 0
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 20 || visited++ >= 400 || elements.size >= 80) return
            if (!node.isVisibleToUser || node.isPassword) return
            val bounds = Rect().also(node::getBoundsInScreen)
            if (!bounds.isEmpty && (node.isClickable || node.isEditable || node.isScrollable ||
                    !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank())) {
                elements += Element(
                    id = "e${elements.size + 1}", label = label(node), fingerprint = nodeFingerprint(node),
                    clickable = node.isClickable, editable = node.isEditable, scrollable = node.isScrollable,
                    bounds = Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom), focused = node.isFocused,
                )
            }
            if (!node.isEditable) for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        lastTargetPackage = targetPackage
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        return Observation(packageName = targetPackage, elements = elements, width = metrics.widthPixels, height = metrics.heightPixels)
    }

    private suspend fun awaitApproval(description: String) {
        check(canNotify()) { "Task notifications were disabled. Stopped." }
        val deferred = CompletableDeferred<Unit>()
        val token = UUID.randomUUID().toString()
        approval = deferred
        approvalToken = token
        AppState.update { it.copy(approval = description, status = "Review the task notification. Approve once or stop.") }
        postNotification(description, token)
        try {
            withTimeout(60_000) { deferred.await() }
        } finally {
            approval = null
            approvalToken = null
            AppState.update { it.copy(approval = null) }
            if (currentCoroutineContext().isActive) postNotification("Continuing at a safe task boundary; checking the current target…")
        }
    }

    internal suspend fun awaitTarget(expected: String) {
        // Approving from the notification shade can temporarily make System UI the active window.
        // Never click that window. Give the user time to dismiss the shade / return to the target.
        val ready = withTimeoutOrNull(8000L) {
            while (true) {
                ensureInteractive()
                if (rootInActiveWindow?.packageName?.toString() == expected) return@withTimeoutOrNull true
                delay(250)
            }
            @Suppress("UNREACHABLE_CODE") false
        }
        check(ready == true) { "Return to the target app, dismiss the notification shade, and start again." }
    }

    @SuppressLint("MissingPermission") // Runtime permission and channel checked below.
    private fun postNotification(description: String, token: String? = null) {
        if (!canNotify()) return
        val open = PendingIntent.getActivity(
            this, 0, checkNotNull(packageManager.getLaunchIntentForPackage(packageName)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun broadcast(action: String, requestCode: Int) = PendingIntent.getBroadcast(
            this, requestCode,
            Intent(this, ApprovalReceiver::class.java).setAction(action).putExtra("token", token).apply {
                // Distinct PendingIntent identity: a stale approval must not acquire a new token.
                if (action == APPROVE) data = Uri.parse("artemis-voice://approval/$token")
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_assistant)
            .setContentTitle(getString(if (token == null) R.string.task_running else R.string.approval_title))
            .setContentText(description)
            .setStyle(Notification.BigTextStyle().bigText(description))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), broadcast(STOP, 2)).build())
        if (token != null) builder.addAction(Notification.Action.Builder(null, getString(R.string.approve), broadcast(APPROVE, 1)).build())
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }
}
