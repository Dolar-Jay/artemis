package dev.artemis.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AssistantState(
    val connected: Boolean = false,
    val running: Boolean = false,
    val status: String = "Ready for a local command.",
    val approval: String? = null,
    val answer: String? = null,
    val phase: RunPhase? = null,
    val paused: Boolean = false,
    val goal: String = "",
    val profile: RunProfile = RunProfile.FLASH,
    val plan: List<String> = emptyList(),
    val events: List<StepEvent> = emptyList(),
    val startedAt: Long = 0,
    val lastLlmCall: LlmCallInfo? = null,
)

/** Process-local only: never persists observations, credentials, or task history. */
object AppState {
    private val mutable = MutableStateFlow(AssistantState())
    val flow = mutable.asStateFlow()
    fun update(transform: (AssistantState) -> AssistantState) = mutable.update(transform)
}
