package dev.artemis.voice

/**
 * Bounded factual event window. Eviction is explicitly disclosed, never presented as a semantic
 * summary. Full opt-in evidence remains in RunJournal. Original Artemis L2/L3 compression is not
 * implemented by this class and must not be inferred from its name.
 */
class PromptLedger(private val maxCharacters: Int = 64_000) {
    init { require(maxCharacters >= 1024) }
    private val events = mutableListOf<StepEvent>()
    private var characters = 0
    private var evicted = 0
    private var clipped = 0

    fun append(event: StepEvent) {
        val limit = maxCharacters / 2
        val stored = if (event.message.length > limit) {
            clipped++
            event.copy(message = event.message.take(limit) + " [remaining event text omitted]")
        } else event
        events += stored
        characters += stored.message.length
        while (characters > maxCharacters && events.size > 1) {
            val latestGuidance = events.indexOfLast { it.kind == "user_guidance" }
            val unpinned = events.indices.firstOrNull { events[it].kind != "plan" && it != latestGuidance }
            val index = unpinned ?: 0
            characters -= events.removeAt(index).message.length
            evicted++
        }
    }
    fun snapshot(): List<StepEvent> {
        val disclosure = if (evicted > 0 || clipped > 0) listOf(StepEvent(0, "history_gap",
            "$evicted older events omitted; $clipped event messages clipped. Do not invent missing details. Full records exist only if local evidence was enabled.")) else emptyList()
        return disclosure + events.toList()
    }
}
