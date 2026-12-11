package dev.artemis.voice

import org.json.JSONArray
import org.json.JSONObject

fun Element.json(index: Int): JSONObject = JSONObject().put("id", id).put("index", index).put("label", label)
    .put("focused", focused).put("clickable", clickable).put("editable", editable).put("scrollable", scrollable)
    .put("bounds", JSONArray(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)))

fun Observation.json(): JSONObject = JSONObject().put("observation_id", id).put("package", packageName)
    .put("width", width).put("height", height)
    .put("visual_issue", visual?.issue)
    .put("image_shared", visual?.let { it.shareWithModel && it.jpeg != null } == true)
    .put("ocr_text", visual?.ocrText)
    .put("ocr_regions", JSONArray().also { array -> visual?.regions?.forEach { region ->
        array.put(JSONObject().put("text", region.text).put("bounds", JSONArray(listOf(region.bounds.left, region.bounds.top, region.bounds.right, region.bounds.bottom))))
    } })
    .put("elements", JSONArray().also { array -> elements.forEachIndexed { index, element -> array.put(element.json(index + 1)) } })

fun AgentAction.Companion.parse(raw: String): AgentAction {
    require(raw.length <= 32_768) { "Action response is too large." }
    val json = JSONObject(raw)
    fun strictString(key: String): String {
        val value = json.get(key)
        require(value is String) { "$key must be a string." }
        return value
    }
    val type = strictString("type")
    require(type in types) { "The model returned an unsupported action." }
    val fields = setOf("observation_id", "type", "arguments", "element_id", "package", "text", "answer")
    require(json.keys().asSequence().all { it in fields }) { "Unknown action fields." }
    fun value(raw: Any?, depth: Int = 0): Any? {
        require(depth < 8) { "Arguments are too deeply nested." }
        return when (raw) {
            null, JSONObject.NULL -> null
            is JSONObject -> raw.keys().asSequence().associateWith { value(raw.get(it), depth + 1) }
            is JSONArray -> (0 until raw.length()).map { value(raw.get(it), depth + 1) }
            is String, is Number, is Boolean -> raw
            else -> error("Unsupported argument value.")
        }
    }
    fun optional(key: String): String = if (json.has(key)) strictString(key) else ""
    val arguments = if (json.has("arguments")) {
        val args = json.getJSONObject("arguments")
        args.keys().asSequence().associateWith { value(args.get(it)) }
    } else emptyMap()
    require(arguments.isEmpty() || setOf("element_id", "package", "text", "answer").none(json::has)) {
        "Do not mix canonical arguments and legacy action fields."
    }
    return AgentAction(strictString("observation_id"), type, optional("element_id"), optional("package"),
        optional("text"), optional("answer"), arguments).also {
        require(it.text.length <= 300) { "Legacy input exceeds 300 characters." }
        require(it.answer.length <= 1500) { "Answer is too long." }
    }
}
