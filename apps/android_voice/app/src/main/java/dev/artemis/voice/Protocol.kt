package dev.artemis.voice

import java.util.UUID

data class Bounds(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
}

data class Element(
    val id: String,
    val label: String,
    val fingerprint: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val bounds: Bounds = Bounds(),
    val focused: Boolean = false,
)

enum class OcrScript { LATIN, DEVANAGARI, GUJARATI }
data class VisionOptions(val enabled: Boolean = false, val ocr: Boolean = false, val shareWithModel: Boolean = false, val script: OcrScript = OcrScript.LATIN) {
    init { require(enabled || (!ocr && !shareWithModel)) }
}
data class TextRegion(val text: String, val bounds: Bounds)
data class VisualEvidence(val jpeg: ByteArray?, val ocrText: String, val regions: List<TextRegion>, val shareWithModel: Boolean, val issue: String? = null) {
    override fun toString(): String = "VisualEvidence(imageBytes=${jpeg?.size ?: 0}, ocrCharacters=${ocrText.length}, shared=$shareWithModel)"
}

data class Observation(
    val id: String = UUID.randomUUID().toString(),
    val packageName: String,
    val elements: List<Element>,
    val width: Int = 0,
    val height: Int = 0,
    val visual: VisualEvidence? = null,
)

/** Canonical arguments retain Artemis names; old scaffold envelopes remain readable. */
data class AgentAction(
    val observationId: String,
    val type: String,
    val elementId: String = "",
    val packageName: String = "",
    val text: String = "",
    val answer: String = "",
    val arguments: Map<String, Any?> = emptyMap(),
) {
    fun call(): ActionCall = when (type) {
        "launch_app" -> ActionCall("manage_app", mapOf("action" to "launch", "app_name" to packageName))
        "back" -> ActionCall("press_key", mapOf("key" to "BACK"))
        "wait" -> ActionCall("wait_for_delay", mapOf("time_in_ms" to 1000))
        "scroll" -> ActionCall("swipe", mapOf("direction" to "up", "target" to elementId.removePrefix("e").toIntOrNull()))
        else -> if (arguments.isNotEmpty()) ActionCall(type, arguments) else ActionCall(type, when (type) {
            "click" -> mapOf("target" to elementId.removePrefix("e").toIntOrNull())
            "input_text" -> mapOf("target" to elementId.removePrefix("e").toIntOrNull(), "text" to text)
            "finish" -> mapOf("answer" to answer)
            else -> emptyMap()
        })
    }

    fun describe(observation: Observation): String {
        val call = call()
        val args = call.arguments
        val target = call.targetElement(observation)?.label ?: args["target_description"]?.toString().orEmpty()
        return when (call.name) {
            "click" -> "Tap $target (${call.int("times", 1)} time(s))"
            "click_sequence" -> "Tap sequence: ${(args["target_descriptions"] as? List<*>)?.joinToString()}"
            "long_press" -> "Long press $target"
            "input_text" -> "Type into “$target”: ${call.string("text")}"
            "swipe" -> "Swipe ${args["direction"] ?: args["gesture"] ?: "between coordinates"} $target"
            "press_key" -> "Press ${call.string("key")}"
            "manage_app" -> "${call.string("action")} app: ${call.string("app_name")}"
            "open_link" -> "Open link in ${call.string("package")}: ${call.string("url")}"
            "wait_for_delay" -> "Wait ${call.int("time_in_ms")} ms"
            "wait_for_text" -> "Wait for “${call.string("text")}” to ${call.string("wait_state", "appear")}"
            "erase_one_char" -> "Erase the last character in the focused field"
            "focus_and_clear_text" -> "Clear $target"
            in auxiliaryTypes -> "${call.name}: ${call.arguments}"
            "report_task_status" -> "Report ${call.string("status")}: ${call.string("explanation")}"
            "finish" -> "Review completion: ${call.string("answer")}"
            else -> error("Unsupported action.")
        }
    }

    companion object {
        val canonicalTypes = setOf(
            "click", "click_sequence", "long_press", "input_text", "swipe", "press_key", "manage_app",
            "wait_for_delay", "wait_for_text", "open_link", "erase_one_char", "focus_and_clear_text",
        )
        val auxiliaryTypes = TaskWorkspace.tools + setOf("ask_explorer", "ask_diagnoser")
        val types = canonicalTypes + auxiliaryTypes + setOf("launch_app", "scroll", "back", "wait", "finish", "report_task_status")
    }
}

data class ActionCall(val name: String, val arguments: Map<String, Any?>) {
    fun string(key: String, default: String? = null): String {
        val value = arguments[key] ?: return default ?: error("Missing $key.")
        require(value is String) { "$key must be a string." }
        return value
    }
    fun int(key: String, default: Int? = null): Int {
        val value = arguments[key] ?: return default ?: error("Missing $key.")
        require(value is Int || value is Long) { "$key must be an integer." }
        val long = (value as Number).toLong()
        require(long in Int.MIN_VALUE..Int.MAX_VALUE) { "$key is out of range." }
        return long.toInt()
    }
    fun boolean(key: String, default: Boolean): Boolean {
        val value = arguments[key] ?: return default
        require(value is Boolean) { "$key must be boolean." }
        return value
    }
    fun targetElement(observation: Observation): Element? {
        val target = arguments["target"]
        if (target !is Int && target !is Long) return null
        return observation.elements.getOrNull((target as Number).toInt() - 1)
    }
    fun duration(): Int = if (arguments.containsKey("duration_ms")) int("duration_ms") else int("duration", 1000)
}

object ActionPolicy {
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val blocked = setOf("android", "com.android.systemui", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.packageinstaller", "com.google.android.packageinstaller")
    private val fields = mapOf(
        "click" to setOf("target", "target_description", "times", "delay_ms"),
        "click_sequence" to setOf("sequence", "target_descriptions", "delay_ms"),
        "long_press" to setOf("target", "target_description", "duration", "duration_ms"),
        "input_text" to setOf("target", "target_description", "text", "clear_exist"),
        "swipe" to setOf("direction", "target", "gesture", "start", "end", "target_description", "duration", "duration_ms"),
        "press_key" to setOf("key"), "manage_app" to setOf("action", "app_name"),
        "wait_for_delay" to setOf("time_in_ms"), "wait_for_text" to setOf("text", "wait_state", "timeout_ms"),
        "open_link" to setOf("url", "package"), "erase_one_char" to emptySet(),
        "focus_and_clear_text" to setOf("target", "target_description"), "finish" to setOf("answer"),
        "report_task_status" to setOf("status", "explanation"),
    )

    fun packages(raw: String, ownPackage: String): Set<String> {
        val packages = raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        require(packages.size in 1..10) { "Allow between 1 and 10 app packages." }
        require(packages.all { packagePattern.matches(it) }) { "Use Android package IDs, not app names." }
        require(packages.none { it in blocked || it == ownPackage }) { "This package cannot be an AI target." }
        return packages
    }

    private fun validateAuxiliary(call: ActionCall) {
        val allowed = when (call.name) {
            "save_note", "append_note" -> setOf("key", "content")
            "read_note" -> setOf("key")
            "list_notes" -> emptySet()
            "update_note" -> setOf("key", "target", "replacement")
            "search_history", "ask_explorer", "ask_diagnoser" -> setOf("query")
            "replay_steps" -> setOf("start_step", "end_step")
            else -> error("Unknown auxiliary tool.")
        }
        require(call.arguments.keys.all { it in allowed }) { "Unknown tool arguments." }
        for (field in allowed - setOf("start_step", "end_step")) {
            val value = call.string(field)
            require(value.length <= if (field in setOf("content", "replacement")) 16_000 else 2000)
            if (field != "replacement" && field != "content") require(value.isNotBlank())
        }
        if (call.name == "replay_steps") {
            val start = call.int("start_step"); val end = call.int("end_step", start)
            require(start >= 0 && end >= start && end - start <= 4)
        }
    }

    fun point(value: Any?): Pair<Int, Int> {
        require(value is List<*> && value.size == 2) { "Expected normalized [x,y] coordinates." }
        fun coordinate(value: Any?): Int {
            require(value is Int || value is Long) { "Coordinates must be integers." }
            val number = (value as Number).toLong()
            require(number in 0..1000) { "Coordinates must be in 0..1000." }
            return number.toInt()
        }
        return coordinate(value[0]) to coordinate(value[1])
    }

    fun validate(action: AgentAction, observation: Observation, allowed: Set<String>) {
        require(action.type in AgentAction.types) { "Unsupported action." }
        require(action.observationId == observation.id) { "The model used an outdated observation." }
        if (action.type == "scroll") {
            val legacy = observation.elements.firstOrNull { it.id == action.elementId }
            require(legacy?.scrollable == true) { "Target is not scrollable." }
        }
        val call = action.call()
        if (call.name in AgentAction.auxiliaryTypes) {
            validateAuxiliary(call)
            return
        }
        require(call.arguments.keys.all { it in fields.getValue(call.name) }) { "Unknown arguments for ${call.name}." }
        fun target(editable: Boolean = false) {
            val raw = call.arguments["target"]
            if (raw is Int || raw is Long) {
                val index = (raw as Number).toLong()
                require(index in 1..observation.elements.size.toLong()) { "Unknown element index." }
                if (editable) require(call.targetElement(observation)?.editable == true) { "Target is not editable." }
            } else {
                point(raw)
                require(call.string("target_description").isNotBlank()) { "Coordinate targets need a description." }
                require(observation.width > 0 && observation.height > 0) { "Display dimensions are unavailable." }
            }
        }
        if (call.name !in setOf("manage_app", "wait_for_delay", "finish", "report_task_status")) {
            require(observation.packageName in allowed) { "No allowed app was observed." }
        }
        when (call.name) {
            "click" -> { target(); require(call.int("times", 1) in 1..20); require(call.int("delay_ms", 100) in 0..2000) }
            "long_press" -> { target(); require(call.duration() in 1..10_000) }
            "input_text" -> { target(editable = true); require(call.string("text").length <= 4000); call.boolean("clear_exist", true) }
            "focus_and_clear_text" -> target(editable = true)
            "click_sequence" -> {
                val sequence = call.arguments["sequence"] as? List<*> ?: error("Missing sequence.")
                val descriptions = call.arguments["target_descriptions"] as? List<*> ?: error("Missing target descriptions.")
                require(sequence.size in 1..20 && descriptions.size == sequence.size) { "Describe each sequence target." }
                sequence.forEach(::point)
                require(descriptions.all { it is String && it.isNotBlank() })
                require(call.int("delay_ms", 50) in 0..2000)
                require(observation.width > 0 && observation.height > 0)
            }
            "swipe" -> {
                val direction = call.arguments["direction"] ?: call.arguments["gesture"]
                if (direction is String) {
                    require(direction in setOf("up", "down", "left", "right"))
                    val scope = call.arguments["target"]
                    if (scope is Number) target()
                    else if (scope != null) {
                        require(scope is List<*> && scope.size == 4)
                        val first = point(scope.take(2)); val last = point(scope.takeLast(2))
                        require(first.first < last.first && first.second < last.second)
                    }
                } else {
                    if (direction is List<*> && direction.size == 4) {
                        point(direction.take(2)); point(direction.takeLast(2))
                    } else { point(call.arguments["start"]); point(call.arguments["end"]) }
                    require(call.string("target_description").isNotBlank())
                }
                require(call.int("duration_ms", call.int("duration", 800)) in 1..10_000)
            }
            "press_key" -> {
                val key = call.string("key").uppercase().removePrefix("KEYCODE_")
                require(key in setOf("HOME", "BACK", "ENTER", "APP_SWITCH"))
                if (key == "ENTER") require(observation.elements.any { it.focused && it.editable }) { "No observed focused input." }
            }
            "erase_one_char" -> require(observation.elements.any { it.focused && it.editable }) { "No observed focused input." }
            "manage_app" -> {
                require(call.string("app_name") in allowed) { "App is outside your allowlist. Use its package ID." }
                require(call.string("action") == "launch") { "Force-stop requires shell privileges; unavailable in this APK." }
            }
            "wait_for_delay" -> require(call.int("time_in_ms") in 0..300_000)
            "wait_for_text" -> {
                require(call.string("text").isNotBlank()); require(call.string("wait_state", "appear") in setOf("appear", "disappear"))
                require(call.int("timeout_ms", 5000) in 1..300_000)
            }
            "open_link" -> {
                val uri = java.net.URI(call.string("url"))
                require(uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null) { "Only ordinary HTTP(S) links are supported." }
                require(call.string("package") in allowed) { "Choose an allowed link-handler package." }
            }
            "report_task_status" -> {
                require(call.string("status") in setOf("completed", "failed"))
                require(call.string("explanation").isNotBlank() && call.string("explanation").length <= 1500)
            }
            "finish" -> require(call.string("answer").isNotBlank() && call.string("answer").length <= 1500)
        }
    }
}
