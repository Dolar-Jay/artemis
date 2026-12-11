package dev.artemis.voice

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Actual on-device action adapter. No ADB/remote worker; every burst remains locally cancellable. */
class AndroidDevice(
    private val service: AssistantService,
    private val allowed: Set<String>,
    private val control: RunControl = RunControl(),
    private val vision: ScreenVision? = null,
) : DeviceGateway {
    private var expectedPackage = ""
    private var actionBoundaryVersion = 0L
    private var actionGuidanceRevision = 0L

    override suspend fun observe(): Observation {
        service.ensureInteractive()
        service.ensureTaskControls()
        if (expectedPackage.isNotEmpty() && service.rootInActiveWindow?.packageName?.toString() !in allowed) {
            service.awaitTarget(expectedPackage)
        }
        control.checkpoint()
        val observed = service.observe(allowed)
        return (vision?.enrich(observed) ?: observed).also {
            if (it.packageName.isNotEmpty()) expectedPackage = it.packageName
        }
    }

    override suspend fun execute(action: AgentAction, observation: Observation) {
        ActionPolicy.validate(action, observation, allowed)
        control.checkpoint()
        currentCoroutineContext().ensureActive()
        service.ensureInteractive()
        service.ensureTaskControls()
        actionBoundaryVersion = control.boundaryVersion
        actionGuidanceRevision = control.revision
        val call = action.call()
        if (call.name !in setOf("manage_app", "wait_for_delay")) {
            service.awaitTarget(observation.packageName)
            checkTarget(observation)
        }
        val usesCoordinates = call.name in setOf("click_sequence", "swipe") ||
            (call.name in setOf("click", "long_press", "input_text", "focus_and_clear_text") && call.arguments["target"] is List<*>)
        if (usesCoordinates && observation.visual?.jpeg != null) {
            val fresh = vision?.enrich(service.observe(allowed))
            check(fresh?.visual?.jpeg?.contentEquals(observation.visual.jpeg) == true) {
                "Visual screen changed or could not be rechecked after approval. Re-observe before coordinate actions."
            }
        }
        control.checkpoint()
        check(actionBoundaryVersion == control.boundaryVersion && actionGuidanceRevision == control.revision) {
            "Task paused or new guidance arrived during action preparation. Re-observe before executing."
        }
        when (call.name) {
            "manage_app" -> {
                val app = call.string("app_name")
                val intent = if (app == "com.android.settings") Intent(Settings.ACTION_SETTINGS).setPackage(app)
                    else service.packageManager.getLaunchIntentForPackage(app)
                checkNotNull(intent) { "App is not installed, visible, or launchable: $app" }
                currentCoroutineContext().ensureActive()
                service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                expectedPackage = app
                service.awaitTarget(app)
            }
            "wait_for_delay" -> delay(call.int("time_in_ms").toLong())
            "wait_for_text" -> {
                val found = withTimeoutOrNull(call.int("timeout_ms", 5000).toLong()) {
                    while (true) {
                        control.checkpoint()
                        checkTarget(observation)
                        val present = service.observe(allowed).elements.any { call.string("text") in it.label }
                        if (present == (call.string("wait_state", "appear") == "appear")) return@withTimeoutOrNull true
                        delay(150)
                    }
                    @Suppress("UNREACHABLE_CODE") false
                }
                check(found == true) { "Timed out waiting for text to ${call.string("wait_state", "appear")}." }
            }
            "click", "long_press" -> {
                val point = targetPoint(call, observation)
                repeat(if (call.name == "click") call.int("times", 1) else 1) { index ->
                    checkTarget(observation)
                    stroke(point.first, point.second, point.first, point.second,
                        if (call.name == "long_press") call.duration().toLong() else 50L, observation)
                    if (index + 1 < call.int("times", 1)) delay(call.int("delay_ms", 100).toLong())
                }
            }
            "click_sequence" -> {
                // Validate the initial screen ONCE. Later taps intentionally target UI revealed by the trigger.
                checkScreen(observation)
                val points = call.arguments.getValue("sequence") as List<*>
                points.forEachIndexed { index, raw ->
                    checkTarget(observation)
                    val point = pixels(ActionPolicy.point(raw), observation)
                    stroke(point.first, point.second, point.first, point.second, 40, observation)
                    if (index < points.lastIndex) delay(call.int("delay_ms", 50).toLong())
                }
            }
            "input_text", "focus_and_clear_text" -> {
                val node = targetNode(call, observation, editable = true)
                check(node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) { "Could not focus input." }
                val text = if (call.name == "focus_and_clear_text") "" else {
                    (if (call.boolean("clear_exist", true)) "" else node.text?.toString().orEmpty()) + call.string("text")
                }
                check(setText(node, text)) { "App rejected text input." }
            }
            "erase_one_char" -> {
                val node = focusedEditable(observation)
                val text = node.text?.toString().orEmpty()
                val next = if (text.isEmpty()) text else text.substring(0, text.offsetByCodePoints(text.length, -1))
                check(setText(node, next)) { "App rejected character deletion." }
            }
            "press_key" -> {
                val key = call.string("key").uppercase().removePrefix("KEYCODE_")
                val success = when (key) {
                    "HOME" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    "BACK" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "APP_SWITCH" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    "ENTER" -> focusedEditable(observation).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    else -> false
                }
                check(success) { "The system/app rejected $key." }
                expectedPackage = "" // Back/Home may legitimately leave the previous app.
            }
            "swipe" -> {
                checkScreen(observation)
                val direction = call.arguments["direction"] ?: call.arguments["gesture"]
                val endpoints: Pair<Pair<Float, Float>, Pair<Float, Float>> = if (direction is String) {
                    val rawScope = call.arguments["target"]
                    val bounds = when (rawScope) {
                        is Number -> findElement(call, observation).let { Rect().also(it::getBoundsInScreen) }
                        is List<*> -> {
                            val from = pixels(ActionPolicy.point(rawScope.take(2)), observation)
                            val to = pixels(ActionPolicy.point(rawScope.takeLast(2)), observation)
                            Rect(from.first.toInt(), from.second.toInt(), to.first.toInt(), to.second.toInt())
                        }
                        else -> Rect(0, 0, observation.width, observation.height)
                    }
                    val x = bounds.exactCenterX(); val y = bounds.exactCenterY()
                    val left = bounds.left + bounds.width() * .2f; val right = bounds.left + bounds.width() * .8f
                    val top = bounds.top + bounds.height() * .2f; val bottom = bounds.top + bounds.height() * .8f
                    when (direction) {
                        "up" -> (x to bottom) to (x to top)
                        "down" -> (x to top) to (x to bottom)
                        "left" -> (right to y) to (left to y)
                        else -> (left to y) to (right to y)
                    }
                } else {
                    val start = if (direction is List<*>) direction.take(2) else call.arguments["start"]
                    val end = if (direction is List<*>) direction.takeLast(2) else call.arguments["end"]
                    pixels(ActionPolicy.point(start), observation) to pixels(ActionPolicy.point(end), observation)
                }
                stroke(endpoints.first.first, endpoints.first.second, endpoints.second.first, endpoints.second.second,
                    call.int("duration_ms", call.int("duration", 800)).toLong(), observation)
            }
            "open_link" -> {
                currentCoroutineContext().ensureActive()
                service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(call.string("url")))
                    .setPackage(call.string("package")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                expectedPackage = call.string("package")
            }
            else -> error("Unsupported native action: ${call.name}")
        }
        currentCoroutineContext().ensureActive()
        // Event-driven settling is still a parity gap; avoid the old unconditional one-second delay.
        if (call.name !in setOf("wait_for_delay", "wait_for_text")) delay(250)
    }

    private fun checkTarget(observation: Observation) {
        service.ensureInteractive()
        service.ensureTaskControls()
        check(service.rootInActiveWindow?.packageName?.toString() == observation.packageName) { "Target app changed." }
    }
    private fun checkScreen(observation: Observation) {
        checkTarget(observation)
        val fresh = service.observe(allowed)
        check(fresh.width == observation.width && fresh.height == observation.height &&
            fresh.elements.map { it.fingerprint } == observation.elements.map { it.fingerprint }) {
            "Screen changed since approval; coordinates are stale."
        }
    }
    private fun pixels(point: Pair<Int, Int>, observation: Observation): Pair<Float, Float> =
        (point.first / 1000f * (observation.width - 1)) to (point.second / 1000f * (observation.height - 1))

    private fun targetPoint(call: ActionCall, observation: Observation): Pair<Float, Float> {
        return if (call.arguments["target"] is Number) {
            val bounds = Rect().also(findElement(call, observation)::getBoundsInScreen)
            bounds.exactCenterX() to bounds.exactCenterY()
        } else {
            checkScreen(observation)
            pixels(ActionPolicy.point(call.arguments["target"]), observation)
        }
    }
    private fun findElement(call: ActionCall, observation: Observation): AccessibilityNodeInfo {
        checkTarget(observation)
        val element = call.targetElement(observation) ?: error("Missing element index.")
        return findNode { service.nodeFingerprint(it) == element.fingerprint }
            ?: error("The approved element is stale or missing.")
    }
    private fun targetNode(call: ActionCall, observation: Observation, editable: Boolean): AccessibilityNodeInfo {
        val node = if (call.arguments["target"] is Number) findElement(call, observation) else {
            checkScreen(observation)
            val point = pixels(ActionPolicy.point(call.arguments["target"]), observation)
            findNode {
                val bounds = Rect().also(it::getBoundsInScreen)
                (!editable || it.isEditable) && bounds.contains(point.first.toInt(), point.second.toInt())
            } ?: error("No editable node at those coordinates.")
        }
        check(node.isEnabled && !node.isPassword && (!editable || node.isEditable)) { "Target is disabled or protected." }
        return node
    }
    private fun focusedEditable(observation: Observation): AccessibilityNodeInfo {
        val node = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        check(node != null && node.isEditable && !node.isPassword && node.isVisibleToUser && node.isEnabled) { "No safe focused text field." }
        check(observation.elements.any { it.focused && it.editable && it.fingerprint == service.nodeFingerprint(node) }) {
            "The focused field changed after observation."
        }
        return node
    }
    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    )
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 20 || visited++ >= 400 || node.isPassword || !node.isVisibleToUser) return null
            if (predicate(node)) return node
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                walk(child, depth + 1)?.let { return it }
            }
            return null
        }
        return service.rootInActiveWindow?.let { walk(it, 0) }
    }
    private suspend fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long, observation: Observation) {
        control.checkpoint()
        check(actionBoundaryVersion == control.boundaryVersion && actionGuidanceRevision == control.revision) { "Paused during gesture preparation; inspect the screen again." }
        checkTarget(observation)
        currentCoroutineContext().ensureActive()
        withTimeout(duration + 2500) {
            suspendCancellableCoroutine { continuation ->
                val path = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
                val accepted = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.cancel(CancellationException("Android cancelled the gesture."))
                    }
                }, Handler(Looper.getMainLooper()))
                if (!accepted) continuation.cancel(IllegalStateException("Android refused gesture dispatch."))
                // Android has no cancel-by-id API. A dispatched stroke can finish after Stop;
                // coroutine cancellation prevents every subsequent stroke/action in the burst.
            }
        }
    }
}
