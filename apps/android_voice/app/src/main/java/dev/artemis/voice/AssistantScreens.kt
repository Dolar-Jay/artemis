package dev.artemis.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

@Composable internal fun AssistantHome(ui: AssistantUiState, task: AssistantState, voice: VoiceState, model: AssistantViewModel,
    onRun: () -> Unit, onMicrophoneSettings: () -> Unit, onDictate: () -> Unit) {
    LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Space.xl),
        contentPadding = PaddingValues(top = Space.lg, bottom = Space.section)) {
        item("intro") {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Icon(Icons.Default.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.local_first), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Text(stringResource(R.string.home_headline), style = MaterialTheme.typography.headlineLarge)
                Text(stringResource(R.string.home_support), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item("composer") {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    OutlinedTextField(value = ui.draft, onValueChange = model::draft, minLines = 3,
                        label = { Text(stringResource(R.string.instruction_label)) },
                        placeholder = { Text(stringResource(R.string.instruction_example)) },
                        supportingText = { Text(stringResource(R.string.instruction_count, NumberFormat.getIntegerInstance().format(ui.draft.length))) },
                        enabled = !task.running, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyUp && event.key == Key.Enter && event.isCtrlPressed && ui.draft.isNotBlank() && !task.running) {
                                onRun(); true
                            } else false
                        })
                    FilledTonalButton(onClick = onDictate, enabled = !task.running, modifier = Modifier.heightIn(min = Space.touch)) {
                        Icon(painterResource(R.drawable.ic_microphone), null, Modifier.size(20.dp))
                        Spacer(Modifier.width(Space.sm))
                        Text(stringResource(if (voice.listening) R.string.stop_listening else R.string.dictate))
                    }
                    if (ui.microphoneDenied) Information(stringResource(R.string.mic_denied), action = stringResource(R.string.microphone_settings), onAction = onMicrophoneSettings)
                    if (voice.listening) LoadingState(voice.status)
                    else Text(voice.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onRun, enabled = ui.draft.isNotBlank() && !task.running && !voice.listening,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(Space.sm)); Text(stringResource(R.string.run_instruction))
                    }
                    Text(stringResource(R.string.review_before_run), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item("shortcuts") {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SectionHeading(R.string.local_shortcuts)
                SettingLink(stringResource(R.string.battery_shortcut), stringResource(R.string.battery_shortcut_detail), Icons.Default.Info, enabled = !task.running) { model.draft("battery level"); onRun() }
                HorizontalDivider()
                SettingLink(stringResource(R.string.settings_shortcut), stringResource(R.string.settings_shortcut_detail), Icons.Default.Settings, enabled = !task.running) { model.draft("open settings"); onRun() }
            }
        }
        item("readiness") {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    Text(stringResource(R.string.online_readiness), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.online_setup_detail), style = MaterialTheme.typography.bodyMedium)
                    ReadinessRow(stringResource(R.string.setup_provider), ui.apiKey.isNotBlank() && UiPolicy.validModel(ui.preferences.model, ui.preferences.provider.name))
                    ReadinessRow(stringResource(R.string.setup_consent), ui.cloudConsent)
                    ReadinessRow(stringResource(R.string.setup_access), task.connected)
                    TextButton(onClick = { model.settingsPage(if (!ui.cloudConsent || ui.apiKey.isBlank()) SettingsPage.REASONING else SettingsPage.DEVICE) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) { Text(stringResource(R.string.review_setup)) }
                }
            }
        }
        item("limits") { Text(stringResource(R.string.experimental_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable private fun ReadinessRow(label: String, ready: Boolean) {
    val state = stringResource(if (ready) R.string.configured else R.string.needs_setup)
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Icon(if (ready) Icons.Default.CheckCircle else Icons.Default.Info, null, Modifier.size(18.dp))
        Text(stringResource(R.string.readiness_item, label, state), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun TaskScreen(ui: AssistantUiState, task: AssistantState, wide: Boolean, model: AssistantViewModel) {
    if (task.goal.isBlank()) {
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize()) { item { EmptyState(R.string.no_task_title, R.string.task_empty, R.string.new_instruction) { model.navigate(Destination.ASSISTANT) } } }
        return
    }
    val summary: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            TaskSummary(task)
            task.approval?.let { approval -> ApprovalPanel(approval, task.paused, model) }
            if (!task.running) {
                Button(onClick = { model.navigate(Destination.ASSISTANT) }) { Text(stringResource(R.string.new_instruction)) }
            } else {
                Information(stringResource(R.string.pause_help))
                GuidanceComposer(ui, model)
            }
            if (task.plan.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    SectionHeading(R.string.task_plan)
                    task.plan.forEachIndexed { index, item -> Text(stringResource(R.string.plan_item, NumberFormat.getIntegerInstance().format(index + 1), item)) }
                }
            }
        }
    }
    // Keep the primary pane at one composition call site so resizing does not recreate its fields.
    // Independent states retain each layout's reading position when switching to/from supporting panes.
    val compactScroll = rememberLazyListState()
    val summaryScroll = rememberLazyListState()
    val evidenceScroll = rememberLazyListState()
    Row(Modifier.widthIn(max = if (wide) 1280.dp else 760.dp).fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Space.section)) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = if (wide) summaryScroll else compactScroll,
            contentPadding = PaddingValues(top = Space.sm, bottom = Space.section), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            item("summary") { summary() }
            if (!wide) {
                item("evidence_heading") { Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) { SectionHeading(R.string.live_evidence); Text(stringResource(R.string.evidence_limit), style = MaterialTheme.typography.bodySmall) } }
                if (task.events.isEmpty()) item { Text(stringResource(R.string.no_events)) }
                itemsIndexed(task.events.asReversed(), key = { _, event -> "${event.turn}-${event.kind}-${event.message.hashCode()}" }) { _, event ->
                    EventRow(event, "live-${task.startedAt}-${event.turn}-${event.kind}-${event.message.hashCode()}")
                }
            }
        }
        if (wide) EventList(task.events, Modifier.weight(1f).fillMaxHeight(), "live-${task.startedAt}", evidenceScroll)
    }
}

@Composable private fun TaskSummary(task: AssistantState) {
    val phase = when {
        task.paused -> R.string.phase_paused
        task.approval != null -> R.string.phase_approval
        task.phase == RunPhase.COMPLETED -> R.string.phase_completed
        task.phase == RunPhase.FAILED -> R.string.phase_failed
        task.phase == RunPhase.CANCELLED -> R.string.phase_stopped
        task.running -> R.string.phase_running
        else -> R.string.phase_result
    }
    Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text(stringResource(phase), style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(task.goal, style = MaterialTheme.typography.headlineMedium)
            // One result, not a duplicated status + answer. Underlying errors remain visible after Stop.
            SelectionContainer { Text(task.answer ?: task.status, style = MaterialTheme.typography.bodyLarge) }
            task.lastLlmCall?.let { info -> Text(stringResource(if (info.fallbackUsed) R.string.last_llm_fallback else R.string.last_llm_primary,
                info.provider.displayName(), info.model), style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (task.running && !task.paused && task.approval == null) LoadingState(stringResource(when (task.phase) {
        RunPhase.VERIFYING -> R.string.checking_goal
        RunPhase.PLANNING -> R.string.planning_task
        else -> R.string.working_task
    }))
}

@Composable private fun ApprovalPanel(description: String, paused: Boolean, model: AssistantViewModel) {
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text(stringResource(R.string.approval_title), style = MaterialTheme.typography.titleLarge)
            SelectionContainer { Text(description, style = MaterialTheme.typography.bodyLarge) }
            Text(stringResource(R.string.approval_help), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { runCatching { AssistantService.instance?.approveFromApp() ?: error(context.getString(R.string.accessibility_disconnected)) }
                .onFailure { model.notice(it.message ?: context.getString(R.string.start_failed)) } }, enabled = !paused) { Text(stringResource(R.string.approve)) }
        }
    }
}

@Composable private fun GuidanceComposer(ui: AssistantUiState, model: AssistantViewModel) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        TextButton(onClick = { expanded = !expanded }) { Text(stringResource(if (expanded) R.string.hide_guidance else R.string.guidance)) }
        if (expanded) {
            OutlinedTextField(ui.guidanceDraft, model::guidance, label = { Text(stringResource(R.string.guidance)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            FilledTonalButton(onClick = {
                runCatching { AssistantService.instance?.guide(ui.guidanceDraft) ?: error(context.getString(R.string.accessibility_disconnected)) }
                    .onSuccess { model.guidance(""); model.notice(context.getString(R.string.guidance_sent)) }
                    .onFailure { model.notice(it.message ?: context.getString(R.string.start_failed)) }
            }, enabled = ui.guidanceDraft.isNotBlank()) { Text(stringResource(R.string.send_guidance)) }
        }
    }
}

@Composable internal fun EventList(events: List<StepEvent>, modifier: Modifier = Modifier, scope: String, scroll: LazyListState) {
    LazyColumn(modifier, state = scroll, contentPadding = PaddingValues(bottom = Space.section), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        item("heading") { SectionHeading(R.string.live_evidence) }
        item("disclosure") { Text(stringResource(R.string.evidence_limit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (events.isEmpty()) item { Text(stringResource(R.string.no_events)) }
        itemsIndexed(events.asReversed(), key = { index, event -> "${event.turn}-${event.kind}-${event.message.hashCode()}" }) { index, event -> EventRow(event, "$scope-${event.turn}-${event.kind}-${event.message.hashCode()}") }
    }
}
