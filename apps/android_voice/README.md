# Artemis Voice — native Android implementation in progress

This is an isolated Kotlin/Jetpack Compose app with executable engine and Android adapters, not just
a design document. **It is not yet a complete port of Artemis and no 99%/performance parity is claimed.**
The existing Python engine, web app, SDK and helper are unchanged.

## Implemented code

| Component | Implementation |
| --- | --- |
| Engine | `AgentEngine.kt`: reactive execution; optional real planner; independent final checker; checker repair feedback; execution-incident feedback; invalid-output retries; repetition detection; cancellation gates; configurable turns (`0 = unlimited`). |
| Original action vocabulary | `CanonicalCatalog.kt` generated directly from `artemis/mcp/action_specs.py`, plus canonical `report_task_status` reporting. Descriptions/parameter names stay synchronized; Android behavior differences remain explicit. |
| Native execution | `AndroidActions.kt`: index/coordinate taps, repeated taps, chained local click sequences, long press, swipes, replace/append text, clear/delete, supported global keys/IME Enter, app launch, explicit-package links, delay and text waits. Force-stop remains privilege-blocked. |
| Validation | `Protocol.kt` / `JsonProtocol.kt`: typed argument checks, current-observation binding, bounds/range checks, required coordinate descriptions, per-app allowlist; live target/fingerprint checks before dispatch. |
| Providers | `LlmClient.kt`: OpenAI, Gemini and Anthropic HTTPS adapters, optional same-provider fallback model, bounded responses, disconnected requests on cancellation, no automatic redirects carrying credentials. |
| Local commands | `LocalCommands.kt`: battery and Settings work from the visible activity with no accessibility, model key, microphone or cloud consent. Home/Back still need accessibility. |
| Permissions | `TaskPreflight` is called by the Run button: local route first, then consent/key/accessibility/notifications only where needed. Microphone requested only on Speak. No automatic task start after a permission grant. |
| Evidence | `HistoryStore.kt`: opt-in app-private SQLite sessions/events; write action intent before side effects; immutable terminal status; interrupted-session recovery; inspect latest records, streaming user-selected JSON export, confirmed deletion. No key/audio storage. |
| Memory | `PromptLedger.kt`: bounded factual window with explicit omission markers. **Not** original async visual/L2/L3 semantic compression. Full event records are retained only if local evidence was enabled. |
| Voice | Explicit system on-device STT and installed non-network TTS; push-to-talk, typed fallback, transcript review, opt-in spoken results. No bundled/provisioned language model yet. |
| Task lifecycle | `RunControl.kt`: cooperative pause/resume, cancellable boundaries and typed guidance revisions. New guidance discards stale model decisions, pending approvals, final checks and unexecuted intents; no automatic side-effect replay. |
| Session tools | `TaskWorkspace.kt`: bounded notes (save/read/list/append/exact-update), keyword history search and recorded-step replay. Real operator routing and errors; session-only, not full original persisted scratchpad/media recall. |
| Expert tools | `LlmClient.kt`: real read-only Explorer/Diagnoser requests over observed evidence, with validated current-element indices. No shell/log privilege or original expert graph is implied. |
| Visual observation | `ScreenVision.kt` / `LocalOcr.kt`: opt-in Accessibility screenshots, known input/foreign-window masks, local Tesseract OCR, normalized OCR regions, and separately enabled model image upload. Protected capture fails explicitly; no bypass. |
| Offline OCR assets | English/Hindi/Gujarati `tessdata_fast` 4.1.0 models bundled under `app/src/main/assets/ocr`, pinned to upstream commit/blob IDs and SHA256. Runtime integrity checks and asset provenance tests; no runtime model-fetch SDK. |
| UI | Task-first Assistant, Live Task, History and Settings screens. Content/font-scale-aware bar/rail/menu navigation and useful supporting/list-detail panes, explicit light/dark role maps and optional dynamic colors, persistent Stop outside scrolling content, focused settings pages, radio/switch semantics, inline validation, searchable lazy app/history lists and expandable evidence. UI labels are externalized; full translations remain open. `AssistantViewModel.kt` retains input/key through rotation; only nonsecret preferences persist. |

The native Pro option is a **partial planner/operator/checker implementation**, not the complete original
LangGraph topology, plan mutation grammar, async midway checkpoints or final settlement ledger.
See [FEATURE_PARITY.md](FEATURE_PARITY.md) and [parity.json](parity.json) for the remaining scope.
Video, complete expert graphs, original memory compression, full provider routing, durable task queue,
original lifecycle semantics and whole-engine behavioral parity remain unfinished. Basic screenshot/OCR,
read-only experts and cooperative pause/resume now have real code, but are not device-validated equivalents.

## Release installer and Play Protect

For an owner-signed, non-debuggable installer use the separate release workflow described in
[RELEASE.md](RELEASE.md). It requires a stable private signing key configured by the owner and
verifies the signer before publishing a prerelease APK, checksum and source metadata. Debug CI
artifacts are not release installers. **Release signing does not guarantee Play Protect acceptance**;
the app retains its declared accessibility capabilities. Do not disable device protection to install.

## Build the Android app

Requirements: JDK 17, full Android SDK platform 35/build tools, and access to Gradle/Google Maven and the restricted Tesseract4Android JitPack dependency repository.
Open **this directory** in Android Studio, or:

```sh
cd apps/android_voice
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
# On an attached emulator/device:
./gradlew :app:connectedDebugAndroidTest
```

Windows: use `gradlew.bat`. APK: `app/build/outputs/apk/debug/app-debug.apk` (ignored by Git).
The wrapper pins Gradle 8.11.1. Dependency versions are a pinned baseline, not a newest-release claim.
`.github/workflows/android-voice.yml` defines core checks, full Android build/lint/JVM tests and test-APK
compilation, plus release lint/build and disposable-key signing verification. Exact results are
attached to each tested commit in the pull request.

## Checks actually run in this workspace

- **51 production-core Kotlin contract checks passed**, using Kotlin 2.1.20 and a local Java 17 runtime.
  They execute the real protocol, engine, prompt ledger, task workspace, run controls and generated
  catalogue, with fake model/device interfaces. They do not emulate Android UI behavior or call a paid model endpoint.
- New non-UI sources pass a **limited API/source type-check** against an API 35 reference JAR and
  actual upstream Tesseract4Android 4.9.0 Java declarations. Generated resource IDs and compile-only
  AndroidX ViewModel declarations were needed. This does **not** verify resolved AndroidX/native
  artifacts, aapt resources, Compose compilation, an installable APK or device behavior.
- **8 additional presentation policy/token checks passed**: large-text-aware navigation/panes,
  validation/search, role coverage and static branded text/outline contrast. Five Compose interaction
  tests are authored but unrun; see [UI_REVIEW.md](UI_REVIEW.md) for remaining rendered/device gates.
- **10 Python tests passed**: eight inventory guards plus two real bundled-model provenance/hash checks.
  Generator drift checks, XML parsing and Python lint/format checks are separate.
- Gradle JVM JSON tests and the three SQLite instrumentation tests are authored but **not run here**.
  The workspace does not have a complete Android SDK/build-toolchain/dependency environment.
- No latency, battery, task-success, security, TalkBack, contrast or large-font/RTL device audit is claimed.

To repeat the SDK-independent executable checks with Kotlin 2.1.20 (including its coroutines JAR):

```sh
cd apps/android_voice
KOTLIN_HOME=/path/to/kotlinc JAVA_HOME=/path/to/jdk tools/run_core_checks.sh
```

`KOTLIN_HOME` may point to the pinned `kotlin-compiler@2.1.20` npm distribution. The script does not
install dependencies or access the network. Core checks also run through the Gradle JVM test suite.

From the repository root:

```sh
python apps/android_voice/tools/check_parity.py
python apps/android_voice/tools/generate_action_catalog.py --check
python -m unittest discover -s apps/android_voice/tools -p 'test_*.py' -v
```

`--require-parity` intentionally fails until the missing/partial/blocked features have reviewed evidence.
Inventory coverage is not behavior/performance certification.

## Try on a non-sensitive device

1. Build/install the debug APK. Start with typed `battery level` in airplane mode: no setup is required.
2. Tap Dictate if desired; grant microphone access just then. If no on-device language service/model is
   installed, type instead. A transcript never runs automatically. TTS needs an installed local voice.
3. Open Settings. For AI tasks select a provider and supported model, enter your own restricted test key, and explicitly
   consent to transmitting the instruction and filtered allowed-app labels. Changing provider clears the key.
4. Use Choose allowed apps and start with Android Settings as the only allowed app. Run guides you to accessibility disclosure
   and notifications if needed. Some sideloaded devices also require manual restricted-settings approval.
5. Select Flash or partial Pro and optionally a turn budget. Review **every external-device action**
   in Live Task or the task notification. Approve once returns to the last observed launchable target;
   otherwise return manually. Read-only helpers/local session notes do not need device-action approval.
   Pause is cooperative, with the 60-second approval deadline still active. Guidance discards obsolete
   pending decisions; Stop cancels future work. Neither can undo an already-dispatched action.
6. Enable local evidence only if you want goals/labels/input/actions/checks retained on this phone. Use
   Inspect, Export or Delete in History. These records can contain personal information.
7. Stop via the app or notification. A stroke already dispatched to Android can finish; cancellation
   prevents subsequent burst strokes/actions. A network call is disconnected rather than allowed to act later.

Do not test banking, payments, purchases, messaging, destructive operations or security changes.
Password nodes, editable values and unallowed apps are excluded from tree observations, but that is
not a complete privacy filter. Model instructions are not a semantic security boundary. Checker results
are model-based evidence judgments, not deterministic proofs or the full original Checker implementation.
Process interruption never auto-replays a pending side effect.

## Service, security and design boundaries

No root, ADB provisioning, local command server, user-tracking/analytics SDK, or remote automation
worker is used. Native AccessibilityService is an on-device OS component, not an added remote service.
Only configured LLM endpoints are used for reasoning; no cloud speech/OCR fallback is implemented.

Keys are held in memory, not persisted; that is not a secret vault. A commercial shared key must never
be bundled in the APK. Production credentials, privacy review, retention policies, distribution-policy
compliance and independent security assessment remain required.

Applied [Material Expressive Skill](https://github.com/asimawdah/material-expressive-skill) guidance:
semantic theme roles, purposeful hierarchy/shape, one primary action, adaptive width, labeled controls,
recovery feedback and Stop access. It is guidance, not a runtime dependency or a completed visual audit.

The target [user flow and permission timing](USER_FLOW_AND_PERMISSIONS.md) remains the design reference;
its implementation-status notes distinguish current code from remaining features.

## Optional visual path

All three switches default off. In Settings, first enable local capture, then enable OCR and/or
separately enable sending images. Session cloud consent is still mandatory for an online task.
English, Hindi+English and Gujarati+English OCR use bundled local models; they do not establish the
same language coverage for speech. OCR initialization currently occurs per observation, so quality,
latency, native ABI support, cancellation and memory behavior must be measured on devices.

Known editable/password areas and foreign windows are masked before OCR/upload. **Custom-drawn secrets
may not be identifiable**; use only non-sensitive test apps. Images stay in memory and are never written
to session history. OCR text can be sent as task evidence and saved when history is enabled. A fresh
redacted-image byte comparison rejects changed visual-coordinate screens after approval; this is
conservative and can reject harmless animation. It is not a semantic visual-stability detector.

For provider protocols, user-key entry, optional fallback, cancellation, tests and live-check limits,
see [LLM verification](LLM_VERIFICATION.md). A built APK does not establish on-device image compatibility.
See [IMPLEMENTATION_NOTES.md](IMPLEMENTATION_NOTES.md) for the Material workflow and verification gates.
