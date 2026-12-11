package dev.artemis.voice

/** Per-run scratchpad and deterministic recall. Never pretends an evicted event is still available. */
class TaskWorkspace(private val maxEvents: Int = 1500) {
    init { require(maxEvents in 1..1500) }
    private val notes = linkedMapOf<String, String>()
    private val events = ArrayDeque<StepEvent>()
    var omittedEvents: Int = 0
        private set
    fun record(event: StepEvent) {
        events.addLast(if (event.message.length <= 16_000) event else event.copy(message = event.message.take(16_000) + " [remaining event text omitted]"))
        while (events.size > maxEvents) { events.removeFirst(); omittedEvents++ }
    }
    fun execute(call: ActionCall): String {
        fun key(): String = call.string("key").also {
            require(Regex("[A-Za-z0-9_. -]{1,80}").matches(it)) { "Use a short plain-text note key." }
        }
        fun content(): String = call.string("content").also { require(it.length <= 16_000) }
        return when (call.name) {
            "save_note" -> {
                val key = key(); require(key in notes || notes.size < 40) { "Session note limit reached." }
                notes[key] = content(); "Saved note '$key'."
            }
            "read_note" -> notes[key()] ?: error("Note not found.")
            "list_notes" -> if (notes.isEmpty()) "No notes saved in this run." else notes.keys.joinToString("\n")
            "append_note" -> {
                val key = key(); val previous = notes[key] ?: error("Note not found.")
                val next = previous + call.string("content")
                require(next.length <= 16_000); notes[key] = next; "Appended to '$key'."
            }
            "update_note" -> {
                val key = key(); val previous = notes[key] ?: error("Note not found.")
                val target = call.string("target"); require(target.isNotEmpty())
                val first = previous.indexOf(target)
                require(first >= 0 && previous.indexOf(target, first + 1) < 0) { "Replacement target must match exactly once." }
                val next = previous.replaceRange(first, first + target.length, call.string("replacement"))
                require(next.length <= 16_000); notes[key] = next; "Updated '$key'."
            }
            "search_history" -> {
                val terms = call.string("query").lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
                require(terms.isNotEmpty())
                val matches = events.toList().asReversed().map { event -> event to terms.count { it in event.message.lowercase() } }
                    .filter { it.second > 0 }.sortedByDescending { it.second }.take(5)
                val result = matches.joinToString("\n") { (event, _) -> "Step ${event.turn} [${event.kind}]: ${event.message.take(1000)}" }
                "Retained-window search ($omittedEvents older records unavailable here):\n" + result.ifBlank { "No matching records." }
            }
            "replay_steps" -> {
                val start = call.int("start_step"); val end = call.int("end_step", start)
                require(start >= 0 && end >= start && end - start <= 4) { "Replay at most five steps." }
                val matching = events.filter { it.turn in start..end }
                "Recorded evidence only, not re-execution ($omittedEvents older records unavailable here):\n" +
                    matching.joinToString("\n") { "Step ${it.turn} [${it.kind}]: ${it.message}" }.take(12_000).ifBlank { "No retained records in that range." }
            }
            else -> error("Not a workspace tool: ${call.name}")
        }
    }
    companion object {
        val tools = setOf("save_note", "read_note", "list_notes", "append_note", "update_note", "search_history", "replay_steps")
    }
}

interface ExpertGateway {
    suspend fun consult(tool: String, query: String, observation: Observation, history: List<StepEvent>): String
}
