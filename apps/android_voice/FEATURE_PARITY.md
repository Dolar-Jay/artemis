# Android parity contract

## Requirement recorded

The Android app must target the existing Artemis behavior and retain **all previously recommended
features in scope**. A reduced observe–act demonstration is **not** the requested finished product.
The existing Python engine remains unchanged and is the behavioral reference.

The user's requested **99%+ task-completion target** must be evaluated on an agreed reference suite;
it is not a guarantee for every app, task, device, or latency metric. No extra runtime backend,
analytics service, or user-journey tracker is authorized. Only configured online LLM services are
allowed in the intended runtime. Essential Android on-device service components are distinct from a
remote service. See [USER_FLOW_AND_PERMISSIONS.md](USER_FLOW_AND_PERMISSIONS.md) for the proposed
user journey, just-in-time access matrix, denial/revocation flows, and acceptance interpretation.

Reference checkout: `351ca8422f7b5b54e80a9c1ce03a222e02415b6b`.

**Current status: experimental native port, NOT feature parity, NOT performance parity.**
No full Gradle/Compose/APK build, accessibility behavior, voice performance, or task-completion
rate has been validated in this workspace. Limited non-UI API/source checks and core contracts are
recorded in README; native source existing is not evidence of working parity.
`parity.json` is the tracked inventory; its statuses describe source coverage, not runtime verification.

## Non-negotiable implementation rules

1. Inventory every canonical action, internal observation tool, backend-independent tool, and agent.
   `tools/check_parity.py` detects drift in those source inventories without importing the Python engine.
   This automated inventory is a floor, not an exhaustive proof of every configuration/runtime behavior.
2. Preserve workflow contracts, not just component names. A Kotlin class named “Planner” is not parity.
3. Preserve current configuration semantics, defaults, feature gates, outcomes, and error propagation,
   or document a proposed migration and obtain approval before treating a difference as acceptable.
4. Missing, partial, blocked, and verified are different statuses. No stubs or UI toggles count as features.
5. Do not change the Python core, its defaults, or its tests to make a smaller Android implementation pass.
6. Local observation, action execution, coordination, speech, OCR, persistence, and safety checks belong
   on the phone. Online model reasoning is allowed; no remote automation server is the target design.
7. Privacy, permission checks, cancellation, and meaningful confirmation cannot be removed for speed.
8. No claim of identical speed or success rate without paired measurements and agreed tolerances.
9. Restricted Android capabilities must produce explicit capability errors, not fabricated success,
   invisible fallback to a remote host, or attempts to bypass Android security.

## Behavior that must be carried across

| Area | Existing source of truth | Android requirement / present gap |
| --- | --- | --- |
| Flash engine | `artemis/agents/flash/runner.py`, `summarizer.py`, `context_compressor.py` | Preserve prompt construction, tool protocol, stop/report semantics, async summaries and history handling. Current native engine implements a partial reactive/role pipeline, not the original Flash transcript/prompt contracts. |
| Pro engine | `artemis/graph/graph.py`, `state.py`, `visibility.py` | Planner → convergence → perception → Operator → execution checks → Validator → Summarizer, including conditional review and exit settlement. A native planner/operator/checker pipeline now executes, but the full original topology remains missing. |
| Plan semantics | `artemis/utils/plan_grammar.py`, `task_tree.py`; Operator/planner tests | Living plans, mutation guardrails, advisory review, active milestone identity, user guidance and continuous-loop semantics. Missing. |
| Validation/recovery | `artemis/agents/validator/` | XML and pixel preconditions, action incidents, Operator recovery, single-action checks versus multi-action bursts. Exact node matching is only a small subset. |
| Verification | `artemis/agents/checker/`, `artemis/graph/checkpoints.py` | Preserve midway/final gates, ledger, concurrency, settlement, repair budgets, assertion policy and machine-readable outcomes. The native independent final checker is only partial; full original checkpoint/settlement semantics remain missing. |
| Actions | `artemis/mcp/action_specs.py`, `action_manifest.py`, `action_executor.py`, `actuators/` | Match declarations, index/coordinate lowering, target descriptions, durations and action-result/error semantics. Canonical `click_sequence` and the other action names now have native implementations. Full schema/default/result/timing equivalence is not yet proved. |
| Perception | `artemis/graph/perception.py`, `artemis/mcp/observation.py`, `artemis/agents/explorer/` | Screenshots + hierarchy, visible-element indexing, coordinate spaces, geometry, Explorer flash/pro/ultra, OCR/object detection/image processing. Native tree reader plus opt-in redacted Accessibility capture, local bundled English/Hindi/Gujarati OCR, and read-only Explorer/image payload path now exist; no device or full original perception contract validation. |
| Provider support | `artemis/llm/`, `artemis/services/llm.py`, config | Per-role model routing, supported providers, fallback, structured output, reliability, cancellation and usage metering. Native OpenAI Chat/Responses, Gemini and Anthropic adapters, output-budget/API selection and same-provider fallback now exist; complete source routing/reliability is not equivalent. |
| Memory | `artemis/memory/`, memory settings in `artemis/resources/config/artemis.jsonc` | Transcript ledger, stable prefix, ephemeral notices, preserved instructions, visual summaries, L2/L3 chunks/eras, context-pressure policies, history search/replay/screenshots. Bounded factual memory, per-run notes, keyword search and record replay now execute. They are not equivalent to original semantic compression, persisted scratchpad and screenshot recall. |
| Long tasks | Flash/Pro runners and config | Preserve long-running behavior and configurable budgets. Hidden 12-step / 5-minute caps have been removed; turn budget is explicit with 0 = unlimited. Long-run original memory/runtime equivalence remains unproved. |
| Diagnostics | diagnoser/log_analyzer agents; `artemis/tools/mobile/*logs*`, `command_tool.py` | Preserve available diagnostics; cross-app logs and ADB shell are privilege-blocked in a normal APK. Explicitly unresolved, not silently removed. |
| Media | `artemis/agents/video_analyzer/`, `artemis/controllers/unified_controller.py` | Native recording/capture with consent, timeline clock, clips, audio constraints, model-native/universal analysis, reliability and cleanup. Native video pipeline not implemented yet. |
| Output | `artemis/agents/outputter/`, SDK outcome/types | Structured reports, expected-output handling, evidence references, outcome versus test findings. Missing. |
| Data engine | `artemis/data_engine/`, admin session/step/replay APIs | Room/files equivalent for sessions, steps, traces, media, notes, summary versions and replay; export and deletion. Opt-in SQLite sessions/events, inspection/export/deletion now exist, but full trace/media/notes schemas are missing. |
| Runtime | `artemis/runtime/`, SDK lifecycle | Local queue, exclusive device ownership, pause/resume, cancellation, lifecycle cleanup, awake policy and interrupted-run reporting. Cancellation, cleanup, interrupted-session reporting, exclusive active-job handling, cooperative pause/resume and stale-guidance invalidation now execute; durable queue and full original resume/awake semantics remain partial. |
| App management | driver + `manage_app` action | App launch, link intents, app discovery, reset/stop/install where permissions allow. No claim that launching equals force-stop/reset/install. |
| Integrations | CLI, Python client, MCP and web interfaces | Existing desktop surfaces remain intact. Android equivalents/optional companion integrations must be explicitly designed; not assumed covered by native UI. |
| Voice extension | Android recommendation, not a Python engine feature | Offline STT/TTS, language/model provisioning, typed fallback, push-to-talk; optional wake word only after privacy/battery review. Partial system on-device integration, untested. |
| Native UI | Android recommendation + Material design guidance | Adaptive light/dark Material UI, permission onboarding, state/recovery screens, TalkBack, large text, RTL, accessible Stop control. Task-first four-destination Compose UI with adaptive navigation/panes, live task/approval/guidance/evidence, app picker and settings state now implemented; Compose build and visual/accessibility audit still pending. |
| Local fast path | Android recommendation | Direct APIs/intents for supported known commands; never label this as identical to the original AI-only action trace. Define and test both paths separately. |
| Safety/privacy | Android recommendation | Per-task consent, allowlist, stale-screen checks, sensitive-action confirmation, injection-resistant boundaries, no credential leakage, retention/deletion, secure production credentials. Partial safeguards, not a complete security boundary. |

All paths in the source-of-truth column are relative to the repository root.

## Defaults that must not be silently changed

Inspect the actual runtime layering in addition to the JSONC file. Examples from this checkout:

- Flash `max_turns: 0` means unlimited; the native turn budget now also uses 0 = unlimited; full runtime configuration layering is still missing.
- Pro planner validation is enabled and advisory, not a rollback gate.
- Midway checks are off by default; final checks are on (subject to runtime switches).
- Validator preconditions are not the Checker's post-hoc goal verification.
- Flash and Pro share generated action declarations. Do not maintain conflicting hand-written dialects.
- History is compressed according to measured context pressure; a bounded factual window with omission notices is not equivalent to the original compression.
- Multi-action timing and `click_sequence` must be tested; per-action LLM round trips break transient targets.
- Provider/model names in config are configuration data, not proof of service availability.

## Architecture decision still required for strict logic parity

**Native Kotlin rewrite (current scaffold)** is not byte-for-byte execution of Python Artemis. Every
ported subsystem needs behavioral fixtures comparing outputs, state transitions and failure contracts.
Do not continue presenting the reduced loop as the final engine.

**Embedded Python on Android** could preserve more orchestration source, but is not yet proven viable
for this dependency stack. Android-compatible wheels/native dependencies, supported Python version,
LangGraph/LangChain/provider SDK behavior, storage paths, lifecycle and local device adapters all need
an explicit feasibility spike. Embedding Python does not grant ADB/shell/root permissions.

**Remote Python execution** would preserve more host behavior but violates the requested local-only
execution architecture. It is not an acceptable silent fallback.

Before selecting the final engine path, compare a minimal embedded-Python feasibility spike with a
contract-tested native port. The current app does not resolve this decision.

## Android capability boundaries — open gaps, not accepted feature removals

A regular app cannot guarantee arbitrary shell commands, cross-app Logcat, silent package
installation/force-stop/reset, private app data, secure-screen capture, or biometric/lock-screen
bypass. Accessibility is not a system privilege. Native APIs can replace some operations; others
require a separately evaluated managed-device/shell-authorized/rooted deployment or remain blocked.
Do not promise that enterprise management or an alternative permission model unlocks every operation.
Never implement protected-content or security bypasses.

Screen capture/recording also needs version-aware APIs, consent/lifecycle handling, secure-window
behavior and capture-rate management. Offline speech/language availability varies by device. The
scaffold's Android 12 minimum is a provisional on-device-STT API choice, not a settled final OS policy.

Google Play Accessibility API and autonomous-action policy compatibility must be checked before
public distribution. Consent alone does not establish policy compliance.

## Performance parity: evidence required

Do not compare the Android app to advertised README numbers. Establish a reproducible reference:

1. Pin this repository revision, model/provider revision, prompts, generation settings and configuration.
2. Use the same physical device, Android/app versions, locale, initial screen/data and tasks for both paths.
3. Repeat paired runs; record run count, network conditions, failures and confidence intervals.
4. Measure success/assertion accuracy, unsupported-action rate, action error/recovery rate, p50/p95
   observation latency, model latency, execution latency, full task latency, token/cost usage, memory,
   battery/thermal behavior and Stop-to-no-further-action latency.
5. Report user approval time separately AND in end-to-end timing. Always-approve scaffold behavior
   differs from source execution and cannot be excluded to imply equal real-world task speed.
6. Test animation/transient targets, index changes, keyboards, rotation, multi-window, network loss,
   permission revocation, process death, protected screens, long histories and cancellation mid-request.
7. Agree on metric tolerances before calling results equivalent; no threshold is fabricated here.

Some metrics (voice onset/recognition accuracy and battery/thermal impact) are new mobile requirements,
not original desktop-engine baselines. Benchmark them separately as well.

## Work sequence (all features remain in scope)

1. Complete inventory + runtime/default audit; determine engine architecture and deployment permissions.
2. Establish build/device test infrastructure and record Python reference fixtures.
3. Match canonical action/observation contracts and expose truthful runtime capabilities.
4. Port/prove Flash including complete history, summaries, provider fallback and transient action timing.
5. Port/prove Pro including planner, Operator, Validator, Checker, recovery and exit settlement.
6. Add full perception/media/expert tools, persistent data engine, replay and structured outputs.
7. Complete offline voice/OCR/model provisioning, native UI, lifecycle and credential/privacy controls.
8. Run parity, performance, safety, accessibility and distribution reviews. Only then claim readiness.

The prototype must not be relabeled “complete” at any earlier step.
