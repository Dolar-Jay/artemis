# User journey, just-in-time permissions, and service boundaries

## Scope and status

This is the **target product flow**, not a statement that the scaffold implements it all.
The requirement remains full Artemis behavioral coverage plus the mobile recommendations; see
[FEATURE_PARITY.md](FEATURE_PARITY.md) and [parity.json](parity.json) for present gaps.

Interpretation of “no added service”: no extra automation backend, analytics SDK, user-journey tracking
service, hosted database, or cloud speech/OCR service. Only configured online LLM services are allowed
in the intended runtime. Describing the user journey here does **not** authorize collecting it.
If “no service” means no Android `Service` component either, that conflicts with the cross-app
AccessibilityService approach and needs a different, explicitly agreed scope. Do not hide that trade-off.

## 1. First launch — explain, do not prompt for everything

1. Show the voice/text entry point and an accurate local-versus-online capability summary.
2. Do not start the microphone, inspect another app, upload screen content, or initiate recording.
3. Explain that basic local commands do not need an LLM. Typed input stays available if speech is absent.
4. Offer setup actions; do not open multiple system permission screens automatically.
5. Show unsupported/unconfigured capabilities honestly. No “99% reliable” onboarding badge.

**Permissions:** none requested automatically. Manifest declarations are not runtime grants.

Implemented: the Run button routes battery/Settings/Stop directly through LocalCommands before
accessibility, model configuration, or cloud consent checks. The executable preflight tests cover
this ordering. Android UI/device behavior still needs on-device validation.

## 2. User selects “Speak”

1. Explain the microphone use in context, then request `RECORD_AUDIO` if not granted.
2. Use a verified local recognizer/model; never silently switch to cloud speech recognition.
3. If the device/model/language is unsupported, offer typed input and optional model provisioning.
4. Show listening and cancellation states. Stop capture when cancelled or when the activity leaves the
   foreground in push-to-talk mode.
5. Show the transcript for review. Recognition does not itself authorize execution or cloud upload.

**Timing:** first microphone use, not app launch. Handle deny, deny-permanently, one-time permission
expiry, and revocation. Ask again only after a relevant user action; provide a Settings link when needed.
The current Android 12+ on-device system recognizer is a provisional implementation, not language parity.

## 3. User submits an instruction — choose local versus online

- **Known local API/intent operation:** run under its actual Android requirements. A battery read needs
  no microphone if typed, no cloud consent, no accessibility, and no storage permission.
- **Cross-app automation:** check required local execution capabilities before starting.
- **LLM reasoning:** obtain informed consent for this session/task's instruction and necessary filtered
  observations, and check provider configuration/connectivity before sending anything.

Cloud consent is an **application privacy decision**, not an Android runtime permission. Granting
microphone or accessibility access is not consent to upload screen content. No raw audio goes to the LLM.

## 4. First cross-app operation — accessibility disclosure and user enablement

1. Explain that the service can read visible app controls and act on the user's behalf.
2. Explain allowed apps, excluded information, filtering limitations, Stop, and cloud observation use.
3. Only after explicit user choice, open Android Accessibility Settings.
4. The user manually enables the service; return to the app and verify actual connection.
5. On affected sideloaded devices, Android may additionally require manual restricted-settings approval.
   Do not programmatically bypass this or claim all devices share the same setup.
6. Let the user choose allowed apps before inspecting/uploading their content.

`BIND_ACCESSIBILITY_SERVICE` is a system binding restriction declared on the service, **not** a dangerous
permission to request with `requestPermissions`. Ordinary apps cannot silently enable themselves.
The service may remain system-bound after a task ends, but task-specific observation must cease when
idle; do not turn its connection into background user-journey collection.

## 5. Before background cross-app execution — establish a Stop surface

1. Explain notification controls and request `POST_NOTIFICATIONS` on Android 13+ after the user elects
   to run a task needing them.
2. Check app-level and channel-level notification availability, not only the permission flag.
3. Post the task status/Stop notification before leaving the app to execute.
4. If the required Stop/approval surface is unavailable, do not silently continue. Explain the missing
   capability or provide an explicitly designed equivalent foreground control.

Implemented: Run performs the notification preflight and guides the user to the runtime prompt or
notification settings when needed. Setup buttons also remain available. Permission results require
another deliberate Run press; no task starts behind an unanswered permission dialog.
A normal notification is **not** a foreground service and does not guarantee process survival.

## 6. Running a task — retain Artemis workflow semantics

```text
Reviewed instruction
    -> local/online routing and capability preflight
    -> selected Flash or Pro engine
    -> local observation -> online reasoning when needed
    -> local validation and required user confirmation
    -> local execution -> verification/recovery
    -> repeat or settle final outcome
```

- Preserve original plan, memory, recovery, media, tool, and outcome semantics; permission UX is not a
  replacement for these subsystems.
- Sensitive/irreversible actions need meaningful confirmation of the actual recipient/content/amount/
  target. Never let the model authorize its own actions.
- The native engine approves **every external-device action**. Session note/search/replay tools and
  read-only expert consultations do not require a separate device-action approval. That is an experimental safety policy and a
  performance difference, not proof of source-equivalent autonomous execution. A final confirmation
  policy must be explicitly designed, reviewed, and benchmarked; do not remove safety to hit a number.
- After confirmation, reacquire/revalidate the target. Permission dialogs and notification shades are
  not target-app controls and must never receive a stale tap.
- Permission loss, unsupported tools, lock screen, stale targets, or cancellation lead to an explicit
  paused/blocked/failed state. Never improvise elevated privileges or report fabricated success.
- Check capabilities again just before the affected operation; onboarding grants are not permanent.

## 7. Screenshots, OCR, and recording — request only the chosen path's access

**Accessibility screenshot path:** supported service/platform combinations need a declared screenshot
capability and user-enabled accessibility. It is not a separate general “screenshot permission” dialog.
Observe rate limits and protected-window failures. Native screenshot support is not implemented yet.

**MediaProjection path:** show Android's capture-consent UI when the user starts a capture session.
Do not reuse a previous projection grant as indefinite authorization. Android 14+ enforces session/token
and foreground-service requirements; implement the version-specific order and lifecycle before enabling
this feature. Requesting microphone access does not grant screen capture.

**Local OCR:** no additional dangerous permission for processing an already-authorized in-memory image.
Bundle models or ask before downloading assets; no cloud OCR fallback. OCR of a screen does not authorize
reading unrelated photos/files.

**Recording audio:** request `RECORD_AUDIO` only if microphone capture is explicitly selected. Other-app
playback capture has separate API, app-policy and protected-content constraints; microphone permission
does not unlock all device audio. Video analysis and audio availability must advertise truthful capabilities.

## 8. Completion, history, and speech output

1. Settle Checker/final-verification results before claiming verified completion. Distinguish task
   completion, assertion failures, unsupported capabilities and model-reported outcomes.
2. Release capture/recording/task resources and remove or finalize the ongoing task notification.
3. Store approved local session evidence under a visible retention policy; provide replay, export and
   deletion when those features are implemented. Do not store provider secrets or unnecessary sensitive text.
4. Speak the result only if the user enabled it and a local voice is available. TTS needs no microphone
   permission. Do not play private results aloud by default.
5. No continuous microphone, screen capture, task tracing, or user-flow analytics after the task.

App-private Room/files storage requires **no broad storage permission**. For user-initiated export use
the system document picker/create-document flow, not blanket filesystem access. Opt-in SQLite evidence, record inspection, streaming document export and confirmed deletion are now
implemented. Full media replay, retention policies and source data-schema parity remain missing.

## Permission/capability matrix

| Capability | Android access | Ask/check when | Denied/unavailable behavior | Scaffold status |
| --- | --- | --- | --- | --- |
| Typed instruction / own UI | None | Always available | Not applicable | Source implemented, untested |
| Battery percentage via API | None | User requests it | Show unavailable result if API fails | Activity-local source implemented; core routing tested |
| Online model | `INTERNET` normal manifest permission + separate cloud consent | Before first task upload; recheck consent each task/session | Keep local commands; report offline/provider error | OpenAI/Gemini/Anthropic partial adapters |
| Voice input | `RECORD_AUDIO` dangerous permission; local engine/model availability | First push-to-talk and each capture preflight | Typed fallback; no cloud STT fallback | System on-device source only |
| Spoken output | Installed local TTS voice; no microphone permission | User opts into reading results | Text-only result | Source only |
| Cross-app UI read/actions | User-enabled AccessibilityService; per-app allowlist | First cross-app task, then operation preflight | Block affected actions; local non-accessibility features remain available | Reduced native source only |
| Task controls | `POST_NOTIFICATIONS` on API 33+ plus enabled channel | Before leaving the app for an approval/Stop-dependent task | Block or keep a deliberately designed equivalent foreground control | Run preflight + setup-button source; device tests pending |
| Screenshot via accessibility | Service screenshot capability, supported API and window | First visual task, then every capture | Explain limitation; do not fabricate an image or bypass protection | Missing |
| Screen recording via projection | System MediaProjection consent; correct foreground-service declarations/lifecycle where required | Each new capture session | Continue only without media if the task/engine can legitimately do so | Missing |
| Microphone recording beyond push-to-talk | Explicit mic consent; microphone foreground-service type/permission if applicable | Only when user starts that recording feature in a permitted foreground context | No mic recording | Not implemented; optional scope decision |
| Local OCR | Authorized source image + installed local model | First OCR-dependent task | Explain/install model; no silent cloud OCR | Missing |
| App launch/discovery | Scoped manifest `<queries>` / launcher intents | Target-app selection and before launch | Report not installed/visible/launchable | Partial |
| App-private history | No broad storage permission | Explicit opt-in before saving task evidence | Non-persistent mode by default | SQLite source implemented; retention-policy gaps remain |
| Export/share evidence | System document picker / URI grants | User selects export | Keep private; do not broaden access | Streaming SAF JSON export source implemented; device tests pending |
| Optional wake word | Separately reviewed always-listening/mic/lifecycle design | Explicit feature opt-in, not general onboarding | Push-to-talk remains | Not implemented; not required for initial flow |

Foreground-service declarations are not a universal permission to run forever. Background-start,
service-type, visible-notification, capture-consent and while-in-use restrictions still apply. Do not
add `specialUse` as a shortcut or claim approval without validating current platform/store requirements.

## Not baseline requirements — do not request “just in case”

- `QUERY_ALL_PACKAGES`: use scoped app discovery unless a separately reviewed requirement justifies it.
- `MANAGE_EXTERNAL_STORAGE`, broad photo/media access: not needed for app-private evidence or export.
- `SYSTEM_ALERT_WINDOW`: not needed for notification controls; assess only if an overlay is explicitly chosen.
- Notification-listener access: not needed merely to read the currently visible accessibility tree.
- Contacts/SMS/call-log permissions: not baseline automation permissions. Any direct data/API feature
  needs its own just-in-time access and distribution-policy review.
- `WRITE_SETTINGS`: special access only for a specifically supported setting operation; not general control.
- `WRITE_SECURE_SETTINGS`, root/shell/device-owner powers: not ordinary runtime grants. Do not include
  them as onboarding steps for an ordinary APK or pretend that accessibility provides them.
- Battery-optimization exemptions: do not demand at first launch; diagnose a demonstrated lifecycle
  need and explain supported options before any explicit user opt-in.

## Recovery journeys to test before release

| Event | Required result |
| --- | --- |
| Microphone denied/revoked or model absent | Keep typed entry; no hidden cloud recording |
| Accessibility disabled during a run | Stop affected execution; show reconnect/block reason |
| Notifications/channel disabled | Stop approval-dependent execution; explain recovery |
| Capture revoked, secure window, or projection ends | Release resources; report missing evidence/capability |
| LLM network loss/timeout | No guessed action; preserve safe local state, retry only under explicit policy |
| Duplicate approval or stale response | Reject old token/observation; no duplicate side effect |
| Target app changes after approval | Re-observe/revalidate; no tap on the new app/system dialog |
| User presses Stop | Cancel queued/in-flight intent to act; no subsequent tool side effect |
| Process death/OS interruption | Mark interrupted; no unreviewed automatic side-effect replay |
| Rotation, large fonts, RTL, split screen | Preserve safe task ownership and accessible controls; do not leak key into saved state |

## “Same 99% performance” acceptance interpretation

The repository README **reports 99%+ AndroidWorld task completion**; that is not a universal 99% promise,
not a latency statistic, and not a verified result for this Android app. It has not been reproduced here.

Record the user's **99%+ completion goal on an agreed reference task suite**, plus full behavioral
coverage and measured speed/cost/resource non-regression against a pinned Artemis baseline. Before
claiming it, define exact tasks/scoring, repetitions, model/configuration, hardware, initial state,
confidence intervals, and accepted metric tolerances. The existing parity document defines the
measurement categories; thresholds beyond the requested success target remain to be agreed.

Blocked tasks, permission failures, unsupported features and app-version failures must be reported in
full-suite results, not silently removed to improve the percentage. A supported-subset score may be
reported separately with its denominator, but is not full Artemis parity. User approval time belongs
in end-to-end timing, even if also reported separately.

No extra permissions, hidden user tracking, remote automation worker, security bypass, or removal of
verification is an acceptable shortcut to a performance target. If an ordinary APK cannot satisfy all
original capabilities, report the unresolved conflict instead of certifying an impossible equivalence.

## Implemented navigation and visual choices

- **Assistant**: editable typed/dictated instruction, explicit Run, independent battery/settings
  shortcuts and honest readiness. No first-launch permission or automatic microphone.
- **Live Task**: actual engine phase/status, plan when provided, latest 100 live events, one-action
  approval, Stop, cooperative Pause/Resume and typed guidance. Guidance has a revision: an older
  undecided/approved/final-check decision is discarded before dispatch/settlement. Paused work is
  memory-only and process death does not resume/replay it. Approval still expires after 60 seconds.
- **History**: real opt-in sessions, event inspection, full SAF export and confirmed deletion. No fake
  sample sessions. Images are never persisted; OCR/notes/guidance can appear in saved events.
- **Settings**: provider/key, session cloud consent, profile/budget, native launchable-app picker,
  just-in-time permission entry points, local retention/TTS, optional dynamic colors and visual choices.
  Nonsecret preferences persist; key, consent, transcript and guidance do not enter saved-state bundles.
- **Visual choices**: capture, local OCR and sending screenshots are distinct settings, all off by
  default. Accessibility screenshot capability is declared in the service; this path is not a hidden
  MediaProjection recording session and does not enable video. Bundled local English/Hindi/Gujarati
  Tesseract models require no runtime model-download service. Known input/foreign-window regions are
  masked, but custom-drawn secrets remain a privacy risk. Protected content is not bypassed.

The four screens and new adapters are source implementations, **not** completed Android build,
TalkBack/large-text/RTL/device verification or measured performance parity.
