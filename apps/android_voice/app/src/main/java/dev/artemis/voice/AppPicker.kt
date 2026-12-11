package dev.artemis.voice

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.NumberFormat

/** A searchable task-sized picker, not hundreds of checkboxes inside a small alert dialog. */
@Composable internal fun AppPicker(ui: AssistantUiState, running: Boolean, model: AssistantViewModel, onDismiss: () -> Unit) {
    val selected = ui.preferences.allowedPackages
    val filtered = ui.installedApps.filter { UiPolicy.matchesApp(it.label, it.packageName, ui.appQuery) }
    val unavailable = selected - ui.installedApps.map { it.packageName }.toSet()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = Space.xl)) {
                Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.allowed_apps), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                }
                Text(stringResource(R.string.selected_app_count, NumberFormat.getIntegerInstance().format(selected.size)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(ui.appQuery, model::appQuery, label = { Text(stringResource(R.string.search_apps)) }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) }, trailingIcon = { if (ui.appQuery.isNotBlank()) IconButton(onClick = { model.appQuery("") }) { Icon(Icons.Default.Clear, stringResource(R.string.clear_search)) } },
                    modifier = Modifier.fillMaxWidth().padding(vertical = Space.md))
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm), contentPadding = PaddingValues(bottom = Space.lg)) {
                    item("hint") { Text(stringResource(R.string.app_picker_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (running) item("locked") { Information(stringResource(R.string.settings_locked)) }
                    if (ui.appsLoading) item("loading") { LoadingState(stringResource(R.string.loading_apps)) }
                    if (ui.appsError) item("error") { Information(stringResource(R.string.apps_failed), error = true, action = stringResource(R.string.retry), onAction = model::loadApps) }
                    if (selected.size >= 10) item("limit") { Information(stringResource(R.string.app_limit_recovery)) }
                    if (!ui.appsLoading && !ui.appsError && filtered.isEmpty()) item("empty") {
                        EmptyState(R.string.no_results_title, if (ui.appQuery.isBlank()) R.string.apps_empty else R.string.apps_no_results,
                            if (ui.appQuery.isBlank()) R.string.retry else R.string.clear_search) { if (ui.appQuery.isBlank()) model.loadApps() else model.appQuery("") }
                    }
                    items(filtered, key = { it.packageName }) { app ->
                        CheckRow(stringResource(R.string.app_choice_label, app.label, app.packageName), app.packageName in selected,
                            !running && (app.packageName in selected || selected.size < 10)) { model.toggleApp(app.packageName) }
                        HorizontalDivider()
                    }
                    if (unavailable.isNotEmpty() && !ui.appsLoading && !ui.appsError) {
                        item("unavailable_heading") { SectionHeading(R.string.unavailable_apps_title) }
                        items(unavailable.toList(), key = { "unavailable-$it" }) { pkg ->
                            CheckRow(stringResource(R.string.unavailable_app, pkg), true, !running) { model.toggleApp(pkg) }
                        }
                    }
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(vertical = Space.md).heightIn(min = Space.touch)) { Text(stringResource(R.string.done)) }
            }
        }
    }
}
