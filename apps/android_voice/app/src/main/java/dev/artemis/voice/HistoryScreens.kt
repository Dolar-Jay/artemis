package dev.artemis.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable internal fun HistoryScreen(ui: AssistantUiState, running: Boolean, wide: Boolean, model: AssistantViewModel,
    onExport: (String) -> Unit, onDelete: () -> Unit) {
    val listState = rememberLazyListState()
    val detailState = rememberSaveable(ui.selectedSession?.id, saver = LazyListState.Saver) { LazyListState() }
    val list: @Composable (Modifier) -> Unit = { modifier -> HistoryList(ui, running, modifier, listState, model, onDelete) }
    if (wide) Row(Modifier.widthIn(max = 1280.dp).fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Space.section)) {
        list(Modifier.weight(1f).fillMaxHeight())
        HistoryDetail(ui, Modifier.weight(1f).fillMaxHeight(), detailState, model, onExport)
    } else if (ui.selectedSession != null) HistoryDetail(ui, Modifier.widthIn(max = SpaceWidth.reading).fillMaxSize(), detailState, model, onExport)
    else list(Modifier.widthIn(max = SpaceWidth.reading).fillMaxSize())
}

@Composable private fun HistoryList(ui: AssistantUiState, running: Boolean, modifier: Modifier, scroll: LazyListState, model: AssistantViewModel, onDelete: () -> Unit) {
    val filtered = ui.sessions.filter { UiPolicy.matchesApp(it.goal, it.status, ui.historyQuery) }
    LazyColumn(modifier, state = scroll, contentPadding = PaddingValues(top = Space.lg, bottom = Space.section), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        item("intro") { Text(stringResource(R.string.history_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (ui.sessions.isNotEmpty()) item("search") {
            OutlinedTextField(ui.historyQuery, model::historyQuery, label = { Text(stringResource(R.string.search_history)) }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) }, trailingIcon = { if (ui.historyQuery.isNotEmpty()) IconButton(onClick = { model.historyQuery("") }) { Icon(Icons.Default.Clear, stringResource(R.string.clear_search)) } }, modifier = Modifier.fillMaxWidth())
        }
        if (ui.historyLoading) item("loading") { LoadingState(stringResource(R.string.loading_history)) }
        if (ui.historyError) item("error") { Information(stringResource(R.string.history_failed), error = true, action = stringResource(R.string.retry), onAction = model::loadHistory) }
        if (!ui.historyLoading && !ui.historyError && ui.sessions.isEmpty()) item("empty") {
            EmptyState(R.string.no_history_title, R.string.history_empty, R.string.history_preferences) { model.settingsPage(SettingsPage.PREFERENCES) }
        }
        if (filtered.isEmpty() && ui.sessions.isNotEmpty()) item("no_results") { EmptyState(R.string.no_results_title, R.string.history_no_results, R.string.clear_search) { model.historyQuery("") } }
        items(filtered, key = { it.id }) { session ->
            val selected = ui.selectedSession?.id == session.id
            Surface(color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.inspect_steps)) { model.selectSession(session) }
                    .semantics { this.selected = selected }.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(session.goal, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.session_metadata, session.status, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(session.startedAt))), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.inspect_steps), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item("refresh") { OutlinedButton(onClick = model::loadHistory, enabled = !ui.historyLoading) { Text(stringResource(R.string.refresh)) } }
        if (ui.sessions.isNotEmpty()) item("delete") {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                HorizontalDivider()
                TextButton(onClick = onDelete, enabled = !running, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete_all)) }
                Text(stringResource(R.string.delete_export_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable private fun HistoryDetail(ui: AssistantUiState, modifier: Modifier, scroll: LazyListState, model: AssistantViewModel, onExport: (String) -> Unit) {
    val selected = ui.selectedSession
    LazyColumn(modifier, state = scroll, contentPadding = PaddingValues(top = Space.lg, bottom = Space.section), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        if (selected == null) item { EmptyState(R.string.select_session_title, R.string.select_session_detail) }
        else {
            item("summary") {
                Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Text(selected.goal, style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.saved_status, selected.status), style = MaterialTheme.typography.labelLarge)
                    FilledTonalButton(onClick = { onExport(selected.id) }) { Text(stringResource(R.string.export_session)) }
                    Text(stringResource(R.string.saved_evidence_limit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (ui.eventsLoading) item("loading") { LoadingState(stringResource(R.string.loading_evidence)) }
            if (ui.eventsError) item("error") { Information(stringResource(R.string.history_failed), error = true, action = stringResource(R.string.retry)) { model.selectSession(selected) } }
            if (!ui.eventsLoading && !ui.eventsError && ui.savedEvents.isEmpty()) item("empty") { Text(stringResource(R.string.saved_no_events)) }
            itemsIndexed(ui.savedEvents, key = { index, _ -> "${selected.id}-$index" }) { index, event -> EventRow(event, "${selected.id}-$index") }
        }
    }
}
