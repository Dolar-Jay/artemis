# Task-first native UI and feature implementation

The corrective [UI review](UI_REVIEW.md) supersedes the initial UI details below: persistent task
controls, focused settings pages, proper selection semantics, complete brand tokens, searchable lazy
collections, inline recovery and font-scale-aware adaptation are implemented. Runtime visual and
accessibility verification remains open.

## Brief before treatment

Primary user: the phone owner giving a reviewed voice/text instruction, then monitoring and approving
local automation. Success is an evidence-checked task result, not a decorative voice animation.
No analytics or user-flow discovery service is used. Original Python source is unchanged.

The linked [Material Expressive skill](https://github.com/asimawdah/material-expressive-skill) was read
as implementation guidance, not a claim that using its name makes the app accessible or complete.
Its workflow informed the following order and source changes:

1. **Structure:** Assistant / Live Task / History / Settings; navigation is separate from Run/Stop.
2. **Primary task:** reviewed text entry, explicit dictation and Run, local shortcuts without setup.
3. **Real state:** retained activity ViewModel, engine phases/events, actual approvals, pause/resume,
   guidance invalidation, session evidence and provider controls. No mock task sessions or fake progress.
4. **Failure paths:** missing key/consent/accessibility/notification gates, typed voice fallback,
   disabled settings during execution, empty/loading/error history and app-picker states, explicit
   unavailable privileged capabilities. Permission grants never silently execute a task.
5. **Semantic foundations:** standard Material 3 light/dark color roles, brand primary/container pair,
   optional OS dynamic colors, scalable typography and shape roles. No invented Expressive APIs.
6. **Purposeful expression:** large instruction container establishes the main task; approval uses a
   distinct semantic container; Stop uses the error/on-error pair. Settings remain restrained. No
   decorative animation blocks execution; standard component feedback remains.
7. **Adaptive/accessibility source work:** actual window thresholds (600dp rail, 840dp task panes),
   wrapped text, start/end spacing, native selection controls and labels, 48dp minimum custom toggle
   rows, heading/status semantics, per-destination saved scroll and in-memory rotation continuity.
   Source preparation is not a TalkBack, contrast, large-text, keyboard, RTL or screenshot audit.

## Working behaviors beyond the UI

- TaskWorkspace: bounded session notes and deterministic evidence search/replay; exact updates reject
  ambiguity. Missing/evicted records are disclosed. Replay never executes actions.
- Explorer/Diagnoser: real provider requests over current observed evidence; read-only, bounded output,
  candidate-index checks. They are not the original expert graph or privileged log/shell agents.
- RunControl: cooperative pause/cancel boundaries. Guidance revisions invalidate stale decisions,
  approvals, intent dispatch and final checks. Device bursts check pause/guidance before later strokes.
- ScreenVision: optional Accessibility capture, known sensitive/foreign-window masks, local OCR,
  separate image-sharing permission setting, protected-capture errors and conservative fresh-image
  comparison for visual coordinate actions. Captures remain in memory.
- LocalOcr: standalone Tesseract4Android 4.9.0; pinned bundled English/Hindi/Gujarati models from
  tessdata_fast 4.1.0, Apache 2.0 license, runtime SHA256 checks. No online model provisioning SDK.
  Model initialization per observation is a known performance optimization target, not parity.

## Evidence and open verification gates

- 51 executable production-core Kotlin checks pass, including notes, recall, expert dispatch,
  cancellation while paused and guidance races at approval, journaling and final verification.
- 10 Python tests pass, including real model-byte SHA256/Git-blob/provenance/license checks.
- New non-UI Kotlin sources pass a limited API/source check against API 35 and actual upstream
  Tesseract4Android Java declarations. Resource-ID declarations and temporary AndroidX ViewModel API
  declarations were required; these are **not** a resolved runtime build.
- Tesseract version/API names were checked against upstream tag 4.9.0 Java sources and README.
  Compose BOM is pinned to 2025.04.01; its resolved Material 3 artifact/signatures have not been
  independently resolved here. Only existing stable-style APIs are used; no newest-release assertion.
- Full Gradle/aapt/Compose/native ABI/APK/lint/JUnit/instrumentation execution remains unverified in
  this sandbox. Google Maven/JitPack/full SDK/JDK are not provisioned here. CI is defined but unrun.
- No device screenshots, network-egress audit, paid provider/image request, OCR quality measurement,
  speech-language certification, security/privacy certification or paired 99% benchmark has run.

Original Pro graph/semantic compression, complete expert/media/output/data-engine contracts, durable
queue, privileged actions and performance parity remain open in `parity.json`. This work is a real
implementation increment, not a declaration that all requested features are complete.
