package dev.artemis.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private lateinit var voice: OfflineVoice
    private lateinit var speaker: OfflineSpeaker
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        voice = OfflineVoice(this)
        speaker = OfflineSpeaker(this)
        val model = ViewModelProvider(this)[AssistantViewModel::class.java]
        setContent {
            val ui by model.state.collectAsStateWithLifecycle()
            ArtemisTheme(ui.preferences.dynamicColor) { AssistantApp(model, voice, speaker) }
        }
    }
    override fun onStop() { voice.cancel(); speaker.stop(); super.onStop() }
    override fun onDestroy() { voice.close(); speaker.close(); super.onDestroy() }
}

internal fun Destination.label(): Int = when (this) {
    Destination.ASSISTANT -> R.string.nav_assistant
    Destination.TASK -> R.string.nav_task
    Destination.HISTORY -> R.string.nav_history
    Destination.SETTINGS -> R.string.nav_settings
}
internal fun SettingsPage.label(): Int = when (this) {
    SettingsPage.REASONING -> R.string.reasoning_settings
    SettingsPage.DEVICE -> R.string.device_settings
    SettingsPage.VISION -> R.string.vision_title
    SettingsPage.PREFERENCES -> R.string.local_preferences
    SettingsPage.LIMITS -> R.string.capability_limits
}

@Composable
private fun AssistantApp(model: AssistantViewModel, voice: OfflineVoice, speaker: OfflineSpeaker) {
    val ui by model.state.collectAsStateWithLifecycle()
    val task by AppState.flow.collectAsStateWithLifecycle()
    val voiceState by voice.state.collectAsStateWithLifecycle()
    val speakerState by speaker.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val screens = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    var disclosure by rememberSaveable { mutableStateOf(false) }
    var apps by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    var navigation by rememberSaveable { mutableStateOf(false) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.microphoneResult(it)
        if (it) voice.start(model::draft) else model.notice(context.getString(R.string.mic_denied))
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.notificationsResult(it)
        model.notice(context.getString(if (it) R.string.notification_granted else R.string.notification_denied))
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), model::export)
    fun notificationSettings() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !ui.notificationsDenied)
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }
    fun back() {
        when {
            ui.destination == Destination.SETTINGS && ui.settingsPage != null -> model.settingsPage(null)
            ui.destination == Destination.HISTORY && ui.selectedSession != null -> model.selectSession(null)
            else -> model.navigate(Destination.ASSISTANT)
        }
    }
    fun run() {
        voice.cancel()
        when (model.runInstruction()) {
            RequiredAccess.ACCESSIBILITY -> disclosure = true
            RequiredAccess.NOTIFICATIONS -> notificationSettings()
            else -> Unit
        }
    }
    LaunchedEffect(ui.notice) {
        val message = ui.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Long)
        if (model.state.value.notice == message) model.clearNotice()
    }
    LaunchedEffect(task.answer) { if (ui.preferences.readAloud) task.answer?.let(speaker::speak) }
    LaunchedEffect(task.running) { if (!task.running && ui.destination == Destination.HISTORY) model.loadHistory() }
    BackHandler(ui.destination != Destination.ASSISTANT) { back() }

    if (disclosure) AlertDialog(onDismissRequest = { disclosure = false },
        icon = { Icon(Icons.Default.Info, null) }, title = { Text(stringResource(R.string.access_title)) },
        text = { Text(stringResource(R.string.access_disclosure), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { disclosure = false; context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text(stringResource(R.string.open_android_settings)) } },
        dismissButton = { TextButton(onClick = { disclosure = false }) { Text(stringResource(R.string.not_now)) } })
    if (delete) AlertDialog(onDismissRequest = { delete = false }, icon = { Icon(Icons.Default.Delete, null) },
        title = { Text(stringResource(R.string.delete_title)) }, text = { Text(stringResource(R.string.delete_body)) },
        confirmButton = { TextButton(onClick = { delete = false; model.deleteHistory() }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete_all)) } },
        dismissButton = { TextButton(onClick = { delete = false }) { Text(stringResource(R.string.cancel)) } })
    if (apps) AppPicker(ui, task.running, model, onDismiss = { apps = false })
    if (navigation) AlertDialog(onDismissRequest = { navigation = false }, title = { Text(stringResource(R.string.navigate)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Destination.entries.forEach { destination -> ChoiceRow(stringResource(destination.label()), selected = ui.destination == destination) {
                navigation = false; model.navigate(destination)
            } }
        } }, confirmButton = { TextButton(onClick = { navigation = false }) { Text(stringResource(R.string.close)) } })

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val layout = UiPolicy.layout(maxWidth.value, maxHeight.value, LocalDensity.current.fontScale)
        Scaffold(modifier = Modifier.imePadding(), containerColor = MaterialTheme.colorScheme.surface, snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
            Column {
                // Deliberately outside all scrolling content: Stop remains available while reading any screen.
                if (task.running) TaskControlBar(task, showViewTask = ui.destination != Destination.TASK,
                    onPause = { if (task.paused) AssistantService.instance?.resumeTask() else AssistantService.instance?.pauseTask() },
                    onStop = { AssistantService.instance?.stopTask() }, onViewTask = { model.navigate(Destination.TASK) })
                if (layout.navigation == NavigationStyle.BAR) NavigationBar {
                    Destination.entries.forEach { destination -> NavigationBarItem(selected = ui.destination == destination, onClick = { model.navigate(destination) },
                        icon = { DestinationIcon(destination) }, label = { Text(stringResource(destination.label())) }) }
                } else Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (layout.navigation == NavigationStyle.RAIL) NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    Destination.entries.forEach { destination -> NavigationRailItem(selected = ui.destination == destination, onClick = { model.navigate(destination) },
                        icon = { DestinationIcon(destination) }, label = { Text(stringResource(destination.label())) }) }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val detail = ui.destination == Destination.SETTINGS && ui.settingsPage != null || ui.destination == Destination.HISTORY && ui.selectedSession != null && !layout.twoPanes
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        if (detail) IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                        else if (layout.navigation == NavigationStyle.MENU) IconButton(onClick = { navigation = true }) { Icon(Icons.Default.Menu, stringResource(R.string.navigate)) }
                        Text(stringResource(if (ui.destination == Destination.SETTINGS) ui.settingsPage?.label() ?: ui.destination.label()
                            else if (ui.destination == Destination.ASSISTANT) R.string.app_name else ui.destination.label()),
                            style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(horizontal = Space.md, vertical = Space.md).semantics { heading() })
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = layout.gutter.dp), contentAlignment = Alignment.TopCenter) {
                        screens.SaveableStateProvider(ui.destination.name) {
                            when (ui.destination) {
                                Destination.ASSISTANT -> AssistantHome(ui, task, voiceState, model,
                                    onRun = ::run, onMicrophoneSettings = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }, onDictate = {
                                        if (voiceState.listening) voice.cancel()
                                        else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) voice.start(model::draft)
                                        else microphone.launch(Manifest.permission.RECORD_AUDIO)
                                    })
                                Destination.TASK -> TaskScreen(ui, task, layout.twoPanes, model)
                                Destination.HISTORY -> HistoryScreen(ui, task.running, layout.twoPanes, model,
                                    onExport = { export.launch(model.prepareExport(it)) }, onDelete = { delete = true })
                                Destination.SETTINGS -> SettingsScreen(ui, task, speakerState, model,
                                    onAccess = { disclosure = true }, onNotifications = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) },
                                    onApps = { apps = true; model.loadApps() })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun DestinationIcon(destination: Destination) {
    Icon(when (destination) { Destination.ASSISTANT -> Icons.Default.Home; Destination.TASK -> Icons.Default.PlayArrow
        Destination.HISTORY -> Icons.AutoMirrored.Filled.List; Destination.SETTINGS -> Icons.Default.Settings }, null)
}

@Composable internal fun TaskControlBar(task: AssistantState, showViewTask: Boolean, onPause: () -> Unit, onStop: () -> Unit, onViewTask: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                OutlinedButton(onClick = onPause,
                    modifier = Modifier.weight(1f).heightIn(min = Space.touch)) { Text(stringResource(if (task.paused) R.string.resume else R.string.pause)) }
                Button(onClick = onStop, modifier = Modifier.weight(1f).heightIn(min = Space.touch),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) { Text(stringResource(R.string.stop)) }
            }
            if (showViewTask) TextButton(onClick = onViewTask, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(if (task.paused) R.string.paused_view_task else if (task.approval != null) R.string.approval_view_task else R.string.task_active))
            }
        }
    }
}
