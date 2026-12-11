# Material Expressive UI review and corrective implementation

## Review outcome: needs runtime verification

The prior four-destination UI was not enough to satisfy the linked skill. This review follows
[SKILL.md and its references](https://github.com/asimawdah/material-expressive-skill): task and hierarchy,
semantic components, foundations, full states, content-driven adaptation, accessibility, then evidence.
This document is not a visual approval or a claim of complete compliance.

## Brief

The phone owner must be able to review an instruction, choose local versus consented online execution,
approve a concrete action, stop it, and inspect the outcome. The instruction is the primary content.
Permissions, model configuration and technical evidence are secondary—not competing first-launch forms.
No permission prompts, listening, screen observation or uploads happen just because the UI opens.

## Concrete defects corrected

| Previous source-level issue | Implemented correction | Source |
| --- | --- | --- |
| Stop scrolled away with task content | Stop/Pause controls live outside scrollable screens, across destinations and above IME insets | `MainActivity.kt` |
| Settings remained one long setup form | Focused Reasoning, Device Access, Vision, Local Preferences and Limits pages; saved per-page scroll | `SettingsScreens.kt` |
| Filter chips represented exclusive configuration choices | Radio groups for provider/profile/OCR language; switches for persistent preferences; checkbox for explicit session consent | `SettingsScreens.kt`, `UiComponents.kt` |
| Key/model/budget errors only appeared after Run | Persistent field labels, inline error/help text, masked key with labeled visibility action, correction preserves input | `SettingsScreens.kt`, `UiPolicy.kt` |
| Missing consent buried below model fields | Consent is at the start of Reasoning, names the selected provider; provider changes clear key and consent | `SettingsScreens.kt`, `AssistantViewModel.kt` |
| Four navigation labels crowded narrow/large-text windows | Width, height and font-scale policy chooses bar, rail or a labeled navigation menu | `UiPolicy.kt`, `MainActivity.kt` |
| Two panes used width thresholds without accounting for pane readability | Supporting/list-detail panes require sufficient usable width after navigation/gutters and text scale; primary task stays at one composition call site | `UiPolicy.kt`, `AssistantScreens.kt`, `HistoryScreens.kt` |
| Theme mixed a custom primary with default unrelated supporting colors | Explicit light/dark semantic role maps, typography/shape/spacing roles, optional complete OS dynamic schemes | `ArtemisTheme.kt`, `UiPolicy.kt` |
| Dense app selection inside a small alert | Full-screen searchable lazy picker, selection count/limit explanation, unavailable-app removal and retry/no-result states | `AppPicker.kt` |
| Long eager event lists and repeated result text | Lazy lists, stable live record keys, expandable evidence, one task result; list-detail history preserves selection and scroll | `AssistantScreens.kt`, `HistoryScreens.kt` |
| Read failures resembled empty history | Distinct loading/error/empty states and contextual Retry; stale concurrent loads cannot replace newer selections | `AssistantViewModel.kt`, `HistoryScreens.kt` |
| Microphone denial lacked durable recovery | Inline denial and app-permission Settings action; typed commands remain available | `AssistantScreens.kt`, `MainActivity.kt` |
| Indeterminate progress had no reduced-motion alternative | Custom waits observe animator scale and retain status text without an animated indicator when disabled | `UiComponents.kt` |

## Intentional expressive treatment

- A large, readable task headline and one rounded composer surface prioritize instruction entry.
- Run is the single emphasized composer action. Dictation is tonal; local shortcuts are quieter rows.
- Task result and action approval use distinct semantic containers with their matching foreground roles.
- Stop is explicitly labeled and separated from navigation; color is not its only signal.
- Settings use calm list rows and headings rather than a stack of equally emphasized cards.
- No custom spring, pulse, waveform or screen animation adds a wait. Built-in Material state feedback
  remains; custom progress has a static text alternative. No experimental Expressive API was added.

## API and dependency evidence

Existing baseline retained: Compose BOM `2025.04.01`, activity-compose `1.10.1`, lifecycle `2.8.7`.
No production dependency was upgraded for visual treatment. Compose UI-test artifacts were added only
for instrumentation. Theme `ColorScheme.copy` role names and `DialogProperties` options were inspected
in official AndroidX source at commit `a2b3a7a1a19ab9ca0431abe76a2dd956c061eb50` (source before the
baseline BOM date). That is **source-reference verification**, not resolution/compilation of the
exact BOM artifacts. A full Gradle build is still a gate.

## Verification actually executed

- **51** existing production-engine/protocol contract checks pass.
- **8** additional executable presentation-policy/token checks pass: navigation/adaptation, model/budget
  validation, multi-term search, explicit role coverage, static branded text contrast >= 4.5:1 and
  button-outline contrast >= 3:1 against checked surfaces.
- **10** Python inventory/model-asset tests pass; source catalogue and Android XML/resource references
  are checked separately.
- Limited non-Compose Android API/source type-check passes using an API 35 reference JAR, actual
  Tesseract Java declarations, generated resource IDs and temporary AndroidX ViewModel declarations.
  This does not verify the Compose files or a resolved AndroidX/native runtime.
- **5** Compose interaction tests authored for switch/radio semantics, disabled selection, large-text
  RTL toggle behavior and persistent Stop dispatch. They have **not** run on a device/emulator here.

## Open acceptance matrix—do not mark these passed from source

- Full Gradle/Compose/resource/APK/lint and instrumentation build/execution.
- Rendered compact/medium/expanded, portrait/landscape, keyboard and resize/fold review.
- 200% text, bold fonts, keyboard focus, TalkBack reading order and permission recovery on real Android.
- Real RTL/localized scripts, mixed-direction identifiers and translation expansion. UI labels are
  externalized; complete Hindi/Gujarati/RTL UI translations are not supplied by this pass.
- Dynamic palettes, disabled/focus/state-layer contrast, screen capture privacy and OLED/dark appearance.
- Animator scale changes and frame behavior on devices. Static token math is not a rendered contrast audit.

No screenshots/emulator are available in this environment. The UI must not be called fully compliant,
visually audited or production-ready until these gates have evidence.
