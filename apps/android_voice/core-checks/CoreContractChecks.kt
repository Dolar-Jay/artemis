package dev.artemis.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Executable against the actual production engine/protocol without an Android SDK or fake stubs. */
object CoreContractChecks {
    suspend fun runAll(): Int {
        var passed = 0
        suspend fun test(name: String, block: suspend () -> Unit) {
            block(); passed++; println("PASS $name")
        }
        fun rejects(block: () -> Unit) {
            var rejected = false
            try { block() } catch (_: IllegalArgumentException) { rejected = true } catch (_: IllegalStateException) { rejected = true }
            check(rejected) { "Expected rejection." }
        }
        val allowed = setOf("com.example.target")
        val element = Element("e1", "Example", "stable", true, true, true, Bounds(10, 20, 110, 120))
        val screen = Observation("current", "com.example.target", listOf(element), 1080, 2400)
        fun action(name: String, args: Map<String, Any?> = emptyMap()) = AgentAction(screen.id, name, arguments = args)
        fun validate(name: String, args: Map<String, Any?> = emptyMap()) = ActionPolicy.validate(action(name, args), screen, allowed)

        test("canonical action inventory is generated from Artemis") {
            val generated = Regex("\\\"name\\\": \\\"([a-z_]+)\\\"").findAll(CanonicalCatalog.declarationsJson).map { it.groupValues[1] }.toSet()
            check(generated == AgentAction.canonicalTypes) { "Generated=$generated; native=${AgentAction.canonicalTypes}" }
        }
        test("canonical indexed click") { validate("click", mapOf("target" to 1)) }
        test("coordinate descriptions are mandatory") { rejects { validate("click", mapOf("target" to listOf(500, 500))) } }
        test("coordinates are bounded and integral") {
            rejects { ActionPolicy.point(listOf(1001, 20)) }; rejects { ActionPolicy.point(listOf(1.5, 2)) }
            check(ActionPolicy.point(listOf(0, 1000)) == (0 to 1000))
        }
        test("click sequence validates every point and description") {
            validate("click_sequence", mapOf("sequence" to listOf(listOf(100, 200), listOf(500, 600)), "target_descriptions" to listOf("show controls", "play")))
            rejects { validate("click_sequence", mapOf("sequence" to listOf(listOf(1, 2)), "target_descriptions" to emptyList<String>())) }
        }
        test("long press keeps canonical duration") {
            validate("long_press", mapOf("target" to 1, "duration" to 1500))
            check(ActionCall("long_press", mapOf("duration" to 1500)).duration() == 1500)
        }
        test("append text is a boolean not a string") {
            validate("input_text", mapOf("target" to 1, "text" to "hello", "clear_exist" to false))
            rejects { validate("input_text", mapOf("target" to 1, "text" to "hello", "clear_exist" to "false")) }
        }
        test("swipe supports direction and coordinate contracts") {
            validate("swipe", mapOf("direction" to "up", "target" to 1))
            validate("swipe", mapOf("start" to listOf(20, 30), "end" to listOf(400, 600), "target_description" to "slider"))
            rejects { validate("swipe", mapOf("direction" to "diagonal")) }
        }
        test("stale observations cannot execute") { rejects { ActionPolicy.validate(action("click", mapOf("target" to 1)).copy(observationId = "old"), screen, allowed) } }
        test("unknown arguments cannot smuggle script execution") { rejects { validate("click", mapOf("target" to 1, "script" to "anything")) } }
        test("unknown indices cannot wrap integer overflow") { rejects { validate("click", mapOf("target" to 4_294_967_297L)) } }
        test("wait uses exact requested milliseconds") { validate("wait_for_delay", mapOf("time_in_ms" to 180_000)); rejects { validate("wait_for_delay", mapOf("time_in_ms" to -1)) } }
        test("text wait validates transition") { validate("wait_for_text", mapOf("text" to "Loaded", "wait_state" to "disappear")); rejects { validate("wait_for_text", mapOf("text" to "Loaded", "wait_state" to "invented")) } }
        test("force stop is honestly blocked") { rejects { validate("manage_app", mapOf("action" to "stop", "app_name" to "com.example.target")) } }
        test("launch must use an allowed package") { validate("manage_app", mapOf("action" to "launch", "app_name" to "com.example.target")); rejects { validate("manage_app", mapOf("action" to "launch", "app_name" to "com.other.app")) } }
        test("link cannot launch arbitrary schemes or unallowed handlers") {
            validate("open_link", mapOf("url" to "https://example.com", "package" to "com.example.target"))
            rejects { validate("open_link", mapOf("url" to "intent://anything", "package" to "com.example.target")) }
            rejects { validate("open_link", mapOf("url" to "https://example.com", "package" to "com.other.app")) }
        }
        test("system permission controllers cannot be AI targets") {
            rejects { ActionPolicy.packages("com.android.permissioncontroller", "dev.artemis.voice") }
            rejects { ActionPolicy.packages("dev.artemis.voice", "dev.artemis.voice") }
        }
        test("typed battery and settings need no extra permission") {
            check(TaskPreflight.next("battery level", false, false, false, false) == RequiredAccess.READY)
            check(TaskPreflight.next("open settings", false, false, false, false) == RequiredAccess.READY)
        }
        test("cross-app permission requests follow preflight order") {
            check(TaskPreflight.next("inspect app", false, false, false, false) == RequiredAccess.CLOUD_CONSENT)
            check(TaskPreflight.next("inspect app", true, false, false, false) == RequiredAccess.MODEL_KEY)
            check(TaskPreflight.next("inspect app", true, true, false, false) == RequiredAccess.ACCESSIBILITY)
            check(TaskPreflight.next("inspect app", true, true, true, false) == RequiredAccess.NOTIFICATIONS)
            check(TaskPreflight.next("inspect app", true, true, true, true) == RequiredAccess.READY)
            check(TaskPreflight.next("go home", false, false, false, false) == RequiredAccess.ACCESSIBILITY)
        }

        test("long-run prompt memory is bounded and discloses eviction") {
            val ledger = PromptLedger(2048)
            ledger.append(StepEvent(0, "plan", "Keep the original milestone"))
            repeat(100) { ledger.append(StepEvent(it, "action", "x".repeat(300))) }
            val kept = ledger.snapshot()
            check(kept.any { it.kind == "plan" } && kept.first().kind == "history_gap")
            check(kept.last().turn == 99 && kept.sumOf { it.message.length } < 2500)
        }
        test("oversized observations are honestly clipped in prompts not fabricated") {
            val ledger = PromptLedger(1024)
            ledger.append(StepEvent(1, "observation", "x".repeat(10_000)))
            check(ledger.snapshot().first().kind == "history_gap")
            check(ledger.snapshot().last().message.contains("omitted"))
        }
        test("workspace notes implement save read append exact update and list") {
            val workspace = TaskWorkspace()
            fun tool(name: String, vararg args: Pair<String, Any?>) = workspace.execute(ActionCall(name, mapOf(*args)))
            tool("save_note", "key" to "trip", "content" to "train at 5")
            tool("append_note", "key" to "trip", "content" to "; bring bag")
            tool("update_note", "key" to "trip", "target" to "5", "replacement" to "6")
            check(tool("read_note", "key" to "trip") == "train at 6; bring bag")
            check(tool("list_notes") == "trip")
            rejects { tool("read_note", "key" to "absent") }
            rejects { tool("save_note", "key" to "../file", "content" to "no") }
        }
        test("ambiguous scratchpad updates are rejected atomically") {
            val workspace = TaskWorkspace()
            workspace.execute(ActionCall("save_note", mapOf("key" to "note", "content" to "same same")))
            rejects { workspace.execute(ActionCall("update_note", mapOf("key" to "note", "target" to "same", "replacement" to "different"))) }
            check(workspace.execute(ActionCall("read_note", mapOf("key" to "note"))) == "same same")
        }
        test("history recall returns step evidence and discloses eviction") {
            val workspace = TaskWorkspace(2)
            workspace.record(StepEvent(1, "action", "old receipt"))
            workspace.record(StepEvent(2, "incident", "receipt not loaded"))
            workspace.record(StepEvent(3, "observation", "receipt loaded"))
            val matches = workspace.execute(ActionCall("search_history", mapOf("query" to "receipt loaded")))
            check(matches.contains("1 older records") && matches.contains("Step 3") && !matches.contains("old receipt"))
            val replay = workspace.execute(ActionCall("replay_steps", mapOf("start_step" to 2, "end_step" to 3)))
            check(replay.contains("not re-execution") && replay.contains("Step 2"))
            rejects { workspace.execute(ActionCall("replay_steps", mapOf("start_step" to 0, "end_step" to 8))) }
        }
        test("auxiliary tool arguments reject smuggled actions") {
            validate("save_note", mapOf("key" to "draft", "content" to "safe"))
            validate("ask_explorer", mapOf("query" to "Locate search"))
            rejects { validate("ask_explorer", mapOf("query" to "locate", "shell" to "anything")) }
            rejects { validate("replay_steps", mapOf("start_step" to 1.5)) }
        }
        test("session tools are executed by engine without external actions or approval") {
            val rig = Fake(screen)
            rig.actions += action("save_note", mapOf("key" to "answer", "content" to "remember 42"))
            rig.actions += action("read_note", mapOf("key" to "answer"))
            var approvals = 0
            val result = rig.engine(gate = ApprovalGate { approvals++ }).run("Remember the answer")
            check(result.succeeded && rig.executions == 0 && approvals == 1)
            check(rig.events.any { it.kind == "tool_result" && it.message.contains("remember 42") })
        }
        test("pause blocks the cooperative boundary until resume") {
            coroutineScope {
                val control = RunControl(); control.pause()
                val waiting = CompletableDeferred<Unit>(); var crossed = false
                val job = launch { waiting.complete(Unit); control.checkpoint(); crossed = true }
                waiting.await(); check(!crossed)
                control.resume(); job.join(); check(crossed)
            }
        }
        test("Stop cancels a paused boundary without resuming") {
            coroutineScope {
                val control = RunControl(); control.pause()
                val waiting = CompletableDeferred<Unit>(); var crossed = false
                val job = launch { waiting.complete(Unit); control.checkpoint(); crossed = true }
                waiting.await(); job.cancelAndJoin(); check(!crossed)
            }
        }
        test("guidance invalidates an approved decision before side effects") {
            val control = RunControl(); val rig = Fake(screen)
            rig.actions += action("click", mapOf("target" to 1))
            var approvals = 0
            val engine = AgentEngine(rig, rig, ApprovalGate { if (approvals++ == 0) control.guide("Do not tap. Just inspect.") }, rig,
                allowed, control = control)
            check(engine.run("Inspect").succeeded)
            check(rig.executions == 0 && rig.events.any { it.kind == "superseded" })
            check(rig.events.any { it.kind == "user_guidance" && it.message.contains("Do not tap") })
        }
        test("guidance history stays bounded and keeps the latest instruction") {
            val ledger = PromptLedger(2048)
            repeat(50) { ledger.append(StepEvent(it, "user_guidance", "$it:" + "x".repeat(400))) }
            check(ledger.snapshot().sumOf { it.message.length } < 2500)
            check(ledger.snapshot().last().message.startsWith("49:"))
        }
        test("visual options need local capture before OCR or upload") {
            rejects { VisionOptions(ocr = true) }; rejects { VisionOptions(shareWithModel = true) }
            check(!VisionOptions().enabled)
            check(!VisualEvidence(byteArrayOf(1, 2, 3), "private screen", emptyList(), false).toString().contains("private screen"))
        }
        test("read-only expert tools are routed to the actual expert interface") {
            val rig = Fake(screen)
            rig.actions += action("ask_explorer", mapOf("query" to "Locate Example"))
            val expert = object : ModelGateway by rig, ExpertGateway {
                override suspend fun consult(tool: String, query: String, observation: Observation, history: List<StepEvent>): String {
                    check(tool == "ask_explorer" && query == "Locate Example")
                    return "Observed current element 1: Example"
                }
            }
            val engine = AgentEngine(expert, rig, ApprovalGate {}, rig, allowed)
            check(engine.run("Inspect").succeeded && rig.executions == 0)
            check(rig.events.any { it.kind == "tool_result" && it.message.contains("Observed current element 1") })
        }
        test("new guidance arriving during final verification cannot produce stale success") {
            val control = RunControl(); val rig = Fake(screen); var checks = 0
            val checking = object : ModelGateway by rig {
                override suspend fun check(goal: String, observation: Observation, proposal: String, history: List<StepEvent>): GoalCheck {
                    if (checks++ == 0) control.guide("Inspect the updated result before completing.")
                    return GoalCheck(Verdict.PASSED, "Current result visible")
                }
            }
            val engine = AgentEngine(checking, rig, ApprovalGate {}, rig, allowed, control = control)
            check(engine.run("Inspect").succeeded && checks == 2)
            check(rig.events.count { it.kind == "check_passed" } == 1)
            check(rig.events.any { it.kind == "superseded" })
        }
        test("guidance arriving while intent is journaled blocks the device side effect") {
            val control = RunControl(); val rig = Fake(screen)
            rig.actions += action("click", mapOf("target" to 1))
            val journal = object : RunJournal by rig {
                override suspend fun append(event: StepEvent) {
                    rig.append(event)
                    if (event.kind == "action_intent") control.guide("Do not tap; review the result instead.")
                }
            }
            val engine = AgentEngine(rig, rig, ApprovalGate {}, journal, allowed, control = control)
            check(engine.run("Inspect").succeeded && rig.executions == 0)
            check(rig.events.any { it.kind == "superseded" })
        }
        test("Flash performs independent final check on a fresh observation") {
            val fake = Fake(screen)
            val result = fake.engine().run("read example")
            check(result.succeeded && fake.plans == 0 && fake.checks == 1 && fake.observations == 2)
            check(fake.finished.single().succeeded)
        }
        test("Pro actually invokes planner before operator") {
            val fake = Fake(screen)
            check(fake.engine(EngineOptions(RunProfile.PRO)).run("read example").succeeded)
            check(fake.plans == 1 && fake.order.indexOf("plan") < fake.order.indexOf("decide"))
        }
        test("checker failure returns feedback and repairs before success") {
            val fake = Fake(screen)
            fake.checkResults += GoalCheck(Verdict.FAILED, "Wrong page")
            fake.checkResults += GoalCheck(Verdict.PASSED, "Expected text visible")
            check(fake.engine().run("read example").succeeded)
            check(fake.feedback.any { it?.contains("Wrong page") == true } && fake.checks == 2)
        }
        test("checker exhaustion cannot be reported as success") {
            val fake = Fake(screen)
            fake.checkResults += GoalCheck(Verdict.INCONCLUSIVE, "No proof")
            check(!fake.engine(EngineOptions(maxRepairs = 0)).run("read example").succeeded)
        }
        test("missing final evidence prevents even a permissive checker from certifying") {
            val fake = Fake(screen.copy(elements = emptyList()))
            check(!fake.engine(EngineOptions(maxRepairs = 0)).run("read example").succeeded)
            check(fake.checks == 0)
        }
        test("execution incidents reach the operator for recovery") {
            val fake = Fake(screen)
            fake.actions += action("click", mapOf("target" to 1))
            fake.failExecution = true
            check(fake.engine().run("read example").succeeded)
            check(fake.events.any { it.kind == "incident" } && fake.feedback.any { it?.contains("Execution incident") == true })
        }
        test("invalid model actions never reach device execution") {
            val fake = Fake(screen)
            repeat(3) { fake.actions += AgentAction("stale", "click", arguments = mapOf("target" to 1)) }
            check(!fake.engine().run("read example").succeeded && fake.executions == 0)
        }
        test("configured budget stops precisely") {
            val fake = Fake(screen)
            repeat(3) { fake.actions += action("wait_for_delay", mapOf("time_in_ms" to 0)) }
            val result = fake.engine(EngineOptions(maxTurns = 2)).run("wait")
            check(!result.succeeded && fake.executions == 2 && result.turns == 2)
        }
        test("unlimited mode is not the previous hidden 12-turn cap") {
            val fake = Fake(screen)
            repeat(15) { fake.actions += action("wait_for_delay", mapOf("time_in_ms" to 0)) }
            check(fake.engine().run("wait then read").succeeded && fake.executions == 15)
        }
        test("canonical completed report still requires an independent checker") {
            val fake = Fake(screen)
            fake.actions += action("report_task_status", mapOf("status" to "completed", "explanation" to "Expected text visible"))
            check(fake.engine().run("read example").succeeded && fake.checks == 1)
        }
        test("canonical failed report terminates honestly without a fake pass") {
            val fake = Fake(screen)
            fake.actions += action("report_task_status", mapOf("status" to "failed", "explanation" to "App is unavailable"))
            val result = fake.engine().run("read example")
            check(!result.succeeded && result.message == "App is unavailable" && fake.checks == 0)
        }
        test("malformed model output is fed back without executing it") {
            val fake = Fake(screen)
            fake.decideErrors = 1
            check(fake.engine().run("read example").succeeded && fake.executions == 0)
            check(fake.feedback.any { it?.contains("Malformed model output") == true })
        }
        test("exhausted provider exchanges do not multiply retries in the engine") {
            for (kind in LlmFailureKind.entries) {
                val fake = Fake(screen)
                var calls = 0
                val model = object : ModelGateway by fake {
                    override suspend fun decide(goal: String, observation: Observation, plan: TaskPlan?, history: List<StepEvent>, feedback: String?): AgentAction {
                        calls++
                        throw LlmFailure(ModelProvider.OPENAI, kind)
                    }
                }
                val result = AgentEngine(model, fake, ApprovalGate {}, fake, allowed).run("read example")
                check(!result.succeeded && calls == 1 && fake.executions == 0)
            }
        }
        test("action intent is journaled before the device side effect") {
            val fake = Fake(screen)
            fake.actions += action("click", mapOf("target" to 1))
            check(fake.engine().run("read example").succeeded)
            check(fake.intentObserved)
            check(fake.events.indexOfFirst { it.kind == "action_intent" } < fake.events.indexOfFirst { it.kind == "action" })
        }
        test("unchanged-screen repetition stops before a third tap") {
            val fake = Fake(screen)
            repeat(3) { fake.actions += action("click", mapOf("target" to 1)) }
            check(!fake.engine().run("click").succeeded && fake.executions == 2)
        }
        test("journal failure blocks the side effect instead of losing its intent") {
            val fake = Fake(screen)
            fake.actions += action("click", mapOf("target" to 1))
            val broken = object : RunJournal {
                override suspend fun append(event: StepEvent) { if (event.kind == "action_intent") error("disk full") }
                override suspend fun finish(outcome: RunOutcome) = Unit
            }
            var failed = false
            try { fake.engine(journal = broken).run("click") } catch (_: IllegalStateException) { failed = true }
            check(failed && fake.executions == 0)
        }
        test("cancellation while approval is pending cannot execute") {
            coroutineScope {
                val fake = Fake(screen)
                fake.actions += action("click", mapOf("target" to 1))
                val entered = CompletableDeferred<Unit>(); val pending = CompletableDeferred<Unit>()
                val job = launch { fake.engine(gate = ApprovalGate { entered.complete(Unit); pending.await() }).run("click") }
                entered.await(); job.cancelAndJoin()
                check(fake.executions == 0 && fake.checks == 0 && fake.phases.last() == RunPhase.CANCELLED)
            }
        }
        test("cancellation immediately after approval cannot execute") {
            coroutineScope {
                val fake = Fake(screen)
                fake.actions += action("click", mapOf("target" to 1))
                val job = launch { fake.engine(gate = ApprovalGate { currentCoroutineContext().cancel() }).run("click") }
                job.join(); check(fake.executions == 0)
            }
        }
        return passed
    }

    private class Fake(val screen: Observation) : ModelGateway, DeviceGateway, RunJournal {
        val actions = ArrayDeque<AgentAction>()
        val checkResults = ArrayDeque<GoalCheck>()
        val events = mutableListOf<StepEvent>()
        val finished = mutableListOf<RunOutcome>()
        val feedback = mutableListOf<String?>()
        val phases = mutableListOf<RunPhase>()
        val order = mutableListOf<String>()
        var plans = 0; var checks = 0; var observations = 0; var executions = 0
        var failExecution = false
        var decideErrors = 0
        var intentObserved = false
        override suspend fun plan(goal: String): TaskPlan { plans++; order += "plan"; return TaskPlan(listOf("Read target")) }
        override suspend fun decide(goal: String, observation: Observation, plan: TaskPlan?, history: List<StepEvent>, feedback: String?): AgentAction {
            order += "decide"; this.feedback += feedback
            if (decideErrors-- > 0) error("Malformed model output")
            return actions.removeFirstOrNull() ?: AgentAction(screen.id, "finish", answer = "Expected text visible")
        }
        override suspend fun check(goal: String, observation: Observation, proposal: String, history: List<StepEvent>): GoalCheck {
            checks++; return checkResults.removeFirstOrNull() ?: GoalCheck(Verdict.PASSED, "Expected text visible")
        }
        override suspend fun observe(): Observation { observations++; return screen }
        override suspend fun execute(action: AgentAction, observation: Observation) {
            executions++
            intentObserved = events.lastOrNull()?.kind == "action_intent"
            if (failExecution) { failExecution = false; error("Target moved") }
        }
        override suspend fun append(event: StepEvent) { events += event }
        override suspend fun finish(outcome: RunOutcome) { finished += outcome }
        fun engine(options: EngineOptions = EngineOptions(), gate: ApprovalGate = ApprovalGate { }, journal: RunJournal = this) = AgentEngine(
            this, this, gate, journal, setOf(screen.packageName), options, onPhase = { phase, _ -> phases += phase },
        )
    }
}

fun main() = runBlocking { println("${CoreContractChecks.runAll()} production-core contract checks passed.") }
