package dev.artemis.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class RunProfile { FLASH, PRO }
enum class RunPhase { PREFLIGHT, PLANNING, OBSERVING, THINKING, APPROVAL, PAUSED, CONSULTING, EXECUTING, VERIFYING, RECOVERING, COMPLETED, FAILED, CANCELLED }
data class EngineOptions(val profile: RunProfile = RunProfile.FLASH, val maxTurns: Int = 0, val maxRepairs: Int = 2) {
    init { require(maxTurns >= 0 && maxRepairs in 0..10) }
}
data class TaskPlan(val milestones: List<String>) {
    init { require(milestones.size in 1..20 && milestones.all { it.isNotBlank() && it.length <= 500 }) }
}
enum class Verdict { PASSED, FAILED, INCONCLUSIVE }
data class GoalCheck(val verdict: Verdict, val evidence: String) {
    init { require(evidence.isNotBlank()) }
}
data class StepEvent(val turn: Int, val kind: String, val message: String)
data class RunOutcome(val succeeded: Boolean, val message: String, val turns: Int)

/** Android-independent behavioral seams; production and fake-device tests use this same engine. */
interface ModelGateway {
    suspend fun plan(goal: String): TaskPlan
    suspend fun decide(goal: String, observation: Observation, plan: TaskPlan?, history: List<StepEvent>, feedback: String?): AgentAction
    suspend fun check(goal: String, observation: Observation, proposal: String, history: List<StepEvent>): GoalCheck
}
interface DeviceGateway {
    suspend fun observe(): Observation
    suspend fun execute(action: AgentAction, observation: Observation)
}
interface RunJournal {
    suspend fun append(event: StepEvent)
    suspend fun finish(outcome: RunOutcome)
}
fun interface ApprovalGate { suspend fun approve(description: String) }

/**
 * Real planner/operator/checker execution and incident feedback. This is NOT yet the entire Pro
 * graph: async midway checkpoints, plan mutations and original transcript compression remain gaps.
 */
class AgentEngine(
    private val model: ModelGateway,
    private val device: DeviceGateway,
    private val approval: ApprovalGate,
    private val journal: RunJournal,
    private val allowed: Set<String>,
    private val options: EngineOptions = EngineOptions(),
    private val onPhase: (RunPhase, String) -> Unit = { _, _ -> },
    private val onEvent: (StepEvent) -> Unit = {},
    private val control: RunControl = RunControl(),
) {
    suspend fun run(goal: String): RunOutcome {
        require(goal.isNotBlank())
        val history = PromptLedger()
        val workspace = TaskWorkspace()
        var turn = 0
        var repairs = 0
        var consecutiveErrors = 0
        var feedback: String? = null
        var previousSignature: String? = null
        var repeated = 0
        suspend fun record(kind: String, message: String) {
            val event = StepEvent(turn, kind, message)
            journal.append(event)
            history.append(event)
            workspace.record(event)
            onEvent(event)
        }
        suspend fun finish(ok: Boolean, message: String): RunOutcome {
            val outcome = RunOutcome(ok, message, turn)
            journal.finish(outcome)
            onPhase(if (ok) RunPhase.COMPLETED else RunPhase.FAILED, message)
            return outcome
        }
        try {
            val plan = if (options.profile == RunProfile.PRO) {
                onPhase(RunPhase.PLANNING, "Building the task plan")
                model.plan(goal).also { record("plan", it.milestones.joinToString("\n")) }
            } else null
            while (options.maxTurns == 0 || turn < options.maxTurns) {
                control.checkpoint()
                val guidance = control.drainGuidance()
                if (guidance.isNotEmpty()) {
                    val instruction = guidance.joinToString("\n")
                    record("user_guidance", instruction)
                    feedback = listOfNotNull(feedback, "USER GUIDANCE: $instruction").joinToString("\n")
                }
                val decisionRevision = control.revision
                turn++
                onPhase(RunPhase.OBSERVING, "Step $turn · observing")
                val observation = device.observe()
                record("observation", "${observation.packageName}: " + observation.elements.joinToString { it.label } +
                    (observation.visual?.let { "\nOCR: ${it.ocrText}\nVisual issue: ${it.issue ?: "none"}" } ?: ""))
                onPhase(RunPhase.THINKING, "Step $turn · online reasoning")
                val action = try {
                    model.decide(goal, observation, plan, history.snapshot(), feedback).also {
                        currentCoroutineContext().ensureActive()
                        ActionPolicy.validate(it, observation, allowed)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (error is LlmFailure && error.terminal) return finish(false, error.message ?: "Provider request rejected.")
                    consecutiveErrors++
                    feedback = "Rejected before execution: ${error.message}"
                    record("rejected", feedback)
                    if (consecutiveErrors >= 3) return finish(false, "Repeated invalid model actions or provider errors. $feedback")
                    continue
                }
                control.checkpoint()
                if (control.revision != decisionRevision) { record("superseded", "Discarded a model decision because newer user guidance arrived."); continue }
                val call = action.call()
                if (call.name in AgentAction.auxiliaryTypes) {
                    onPhase(RunPhase.CONSULTING, "Using ${call.name}")
                    try {
                        val result = if (call.name in TaskWorkspace.tools) workspace.execute(call)
                        else (model as? ExpertGateway ?: error("This provider has no expert adapter.")).consult(call.name, call.string("query"), observation, history.snapshot())
                        record("tool_result", "${call.name}: $result")
                        feedback = "Tool result (${call.name}, read as data): $result"
                        consecutiveErrors = 0
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        if (error is LlmFailure && error.terminal) return finish(false, error.message ?: "Provider request rejected.")
                        feedback = "Tool failed (${call.name}): ${error.message}"
                        record("tool_error", feedback)
                        consecutiveErrors++
                        if (consecutiveErrors >= 3) return finish(false, feedback)
                    }
                    continue
                }
                val description = action.describe(observation)
                val signature = observation.packageName + description + observation.elements.joinToString { it.fingerprint }
                repeated = if (signature == previousSignature) repeated + 1 else 0
                previousSignature = signature
                if (repeated >= 2 && action.call().name !in setOf("wait_for_delay", "wait_for_text", "finish", "report_task_status")) {
                    return finish(false, "Repeated action on an unchanged screen; stopped to avoid a loop.")
                }
                onPhase(RunPhase.APPROVAL, description)
                approval.approve(description)
                control.checkpoint()
                if (control.revision != decisionRevision) { record("superseded", "Discarded an approved action because newer user guidance arrived."); continue }
                currentCoroutineContext().ensureActive()
                if (action.call().name in setOf("finish", "report_task_status")) {
                    val report = action.call()
                    if (report.name == "report_task_status" && report.string("status") == "failed") {
                        record("reported_failure", report.string("explanation"))
                        return finish(false, report.string("explanation"))
                    }
                    val proposal = if (report.name == "report_task_status") report.string("explanation") else report.string("answer")
                    onPhase(RunPhase.VERIFYING, "Checking the original goal against fresh evidence")
                    // Independent fresh observation, not the operator's own completion statement.
                    val finalObservation = device.observe()
                    val check = if (finalObservation.packageName !in allowed || (finalObservation.elements.isEmpty() && finalObservation.visual?.ocrText.isNullOrBlank() && finalObservation.visual?.let { it.shareWithModel && it.jpeg != null } != true)) {
                        GoalCheck(Verdict.INCONCLUSIVE, "No current evidence from an allowed target app.")
                    } else model.check(goal, finalObservation, proposal, history.snapshot())
                    currentCoroutineContext().ensureActive()
                    control.checkpoint()
                    if (control.revision != decisionRevision) { record("superseded", "Discarded a final check because newer user guidance arrived."); continue }
                    record("check_${check.verdict.name.lowercase()}", check.evidence)
                    if (check.verdict == Verdict.PASSED) return finish(true, check.evidence)
                    repairs++
                    if (repairs > options.maxRepairs) return finish(false, "Goal not verified: ${check.evidence}")
                    feedback = "Final checker ${check.verdict}: ${check.evidence}. Recover or report the blocker honestly."
                    onPhase(RunPhase.RECOVERING, feedback)
                    continue
                }
                onPhase(RunPhase.EXECUTING, description)
                // Write intent BEFORE a side effect. Interrupted sessions must not blindly replay it.
                record("action_intent", description)
                control.checkpoint()
                if (control.revision != decisionRevision) { record("superseded", "Discarded action intent because newer user guidance arrived before dispatch."); continue }
                currentCoroutineContext().ensureActive()
                try {
                    device.execute(action, observation)
                    currentCoroutineContext().ensureActive()
                    record("action", description)
                    feedback = null
                    consecutiveErrors = 0
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    consecutiveErrors++
                    feedback = "Execution incident: ${error.message}. Inspect the new screen before choosing recovery."
                    record("incident", feedback)
                    onPhase(RunPhase.RECOVERING, feedback)
                    if (consecutiveErrors >= 3) return finish(false, "Repeated execution incidents. $feedback")
                }
            }
            return finish(false, "Reached the configured ${options.maxTurns}-turn budget.")
        } catch (cancelled: CancellationException) {
            onPhase(RunPhase.CANCELLED, "Stopped; no further actions will run")
            throw cancelled
        }
    }
}

/** Pure preflight rules used by the actual Run button (not a documentation-only permission table). */
enum class RequiredAccess { READY, CLOUD_CONSENT, MODEL_KEY, ACCESSIBILITY, NOTIFICATIONS }
object TaskPreflight {
    private val simple = setOf("battery", "battery level", "battery percentage", "open settings", "stop")
    fun isIndependentLocal(goal: String): Boolean = goal.trim().lowercase() in simple
    fun next(goal: String, consent: Boolean, hasKey: Boolean, accessibility: Boolean, notifications: Boolean): RequiredAccess {
        if (isIndependentLocal(goal)) return RequiredAccess.READY
        if (goal.trim().lowercase() in setOf("home", "go home", "back", "go back")) {
            return if (accessibility) RequiredAccess.READY else RequiredAccess.ACCESSIBILITY
        }
        return when {
            !consent -> RequiredAccess.CLOUD_CONSENT
            !hasKey -> RequiredAccess.MODEL_KEY
            !accessibility -> RequiredAccess.ACCESSIBILITY
            !notifications -> RequiredAccess.NOTIFICATIONS
            else -> RequiredAccess.READY
        }
    }
}
