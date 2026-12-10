package com.atanu.photosorter

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.atanu.photosorter.job.JobState
import com.atanu.photosorter.ui.Ask
import com.atanu.photosorter.ui.BusyDaysScreen
import com.atanu.photosorter.ui.Colors
import com.atanu.photosorter.ui.DoneScreen
import com.atanu.photosorter.ui.EventsScreen
import com.atanu.photosorter.ui.PreviewScreen
import com.atanu.photosorter.core.DateSource
import com.atanu.photosorter.ui.FolderPicker
import com.atanu.photosorter.ui.HistoryScreen
import com.atanu.photosorter.ui.HomeScreen
import com.atanu.photosorter.ui.PermissionScreen
import com.atanu.photosorter.ui.PhotoSorterTheme
import com.atanu.photosorter.ui.ProgressScreen
import com.atanu.photosorter.ui.SettingsScreen
import com.atanu.photosorter.ui.SummaryScreen
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PhotoSorterTheme { Root(application as App) } }
    }
}

private fun launch(app: App, mode: String, folder: File, includeSubfolders: Boolean) {
    when (mode) {
        "date" -> app.jobs.startDate(folder, includeSubfolders)
        "events" -> app.jobs.startEvents(folder, includeSubfolders)
        "preview" -> app.jobs.startPreview(folder, includeSubfolders)
        else -> app.jobs.startPlanMode(mode, folder, includeSubfolders)
    }
}

private enum class Tab(val label: String) { HOME("Home"), HISTORY("History"), SETTINGS("Settings") }

@Composable
private fun Root(app: App) {
    var allowed by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    LifecycleResumeEffect(Unit) {
        allowed = Environment.isExternalStorageManager()
        onPauseOrDispose {}
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(allowed) {
        // Without it the sort still runs; only its progress notification is hidden.
        if (allowed && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val state by app.jobs.state.collectAsState()
    val changes by app.jobs.changes.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var settings by remember { mutableStateOf(app.settings.value) }
    var historyNote by remember { mutableStateOf("") }
    fun save(change: (com.atanu.photosorter.data.Settings) -> com.atanu.photosorter.data.Settings) {
        app.settings.update(change)
        settings = app.settings.value
    }
    var asking by remember { mutableStateOf<String?>(null) } // the mode whose warning is up
    var choosingDate by remember { mutableStateOf(false) }
    val folder = settings.lastFolder.takeIf { it.isNotEmpty() }?.let(::File)
    val flow = state !is JobState.Idle && state !is JobState.Problem // a sort is being set up or run

    Scaffold(
        containerColor = Colors.bg,
        bottomBar = {
            if (allowed && !flow && !picking) {
                NavigationBar(containerColor = Colors.panel) {
                    for (t in Tab.entries) {
                        NavigationBarItem(selected = tab == t, onClick = { tab = t },
                            icon = {
                                Icon(when (t) {
                                    Tab.HOME -> Icons.Filled.Home
                                    Tab.HISTORY -> Icons.Filled.List
                                    Tab.SETTINGS -> Icons.Filled.Settings
                                }, null)
                            },
                            label = { Text(t.label) })
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val s = state
            when {
                !allowed -> PermissionScreen()
                s is JobState.Working -> ProgressScreen(s, app.jobs::cancel, canCancel = true)
                s is JobState.BusyDays -> BusyDaysScreen(s,
                    onDone = { names -> app.jobs.planDateWith(s.scan, s.includeSubfolders, names) },
                    onHome = app.jobs::goHome)
                s is JobState.Summary -> SummaryScreen(s, onBack = app.jobs::goHome, onGo = { app.jobs.go(s) })
                s is JobState.Events -> EventsScreen(s,
                    onContinue = { events, names, skipped -> app.jobs.planEventsWith(s, events, names, skipped) },
                    onHome = app.jobs::goHome)
                s is JobState.Preview -> PreviewScreen(s, app.runsDir, settings.previewFolders,
                    onFolders = { list -> save { it.copy(previewFolders = list) } },
                    onDone = { app.jobs.finishPreview(s) })
                s is JobState.Done -> DoneScreen(s, onUndo = { app.jobs.undoDone(s) }, onHome = app.jobs::goHome)
                picking -> FolderPicker(folder ?: Environment.getExternalStorageDirectory(),
                    onPicked = { picked -> save { it.copy(lastFolder = picked.path) }; picking = false },
                    onClose = { picking = false })
                tab == Tab.HISTORY -> HistoryScreen(app.runsDir, changes, historyNote) { runId ->
                    historyNote = ""
                    app.jobs.undoFromHistory(runId) { historyNote = it }
                }
                tab == Tab.SETTINGS -> SettingsScreen(app.runsDir, BuildConfig.VERSION_NAME, settings, ::save)
                else -> HomeScreen(folder, settings.includeSubfolders,
                    onChooseFolder = { picking = true },
                    onSubfolders = { on -> save { it.copy(includeSubfolders = on) } },
                    onStart = { mode ->
                        if (folder != null) {
                            val every = mode == "extension" || mode == "all_dates"
                            when {
                                every && settings.includeSubfolders -> asking = mode
                                mode == "all_dates" -> choosingDate = true
                                else -> launch(app, mode, folder, settings.includeSubfolders)
                            }
                        }
                    })
            }
            asking?.let { mode ->
                Ask("Include subfolders?", "This sorts every file, of any type. Files in subfolders may belong to " +
                    "apps or projects that expect them where they are. Nothing moves before you see the summary.",
                    "Continue", onYes = {
                        asking = null
                        if (mode == "all_dates") choosingDate = true
                        else if (folder != null) launch(app, mode, folder, true)
                    }, onNo = { asking = null })
            }
            if (choosingDate && folder != null) {
                Ask("Which date?", "Photos and videos use the date they were taken. For every other file: " +
                    "the date it was last modified, or the date it was created? Many phones keep no created " +
                    "date; then the modified date is used.", "Modified",
                    onYes = { choosingDate = false; app.jobs.startAllDates(folder, settings.includeSubfolders, DateSource.MODIFIED) },
                    onNo = { choosingDate = false; app.jobs.startAllDates(folder, settings.includeSubfolders, DateSource.CREATED) },
                    no = "Created", onDismiss = { choosingDate = false })
            }
            (state as? JobState.Problem)?.let { problem ->
                Ask("Something went wrong", problem.message, "OK", onYes = app.jobs::goHome,
                    onNo = app.jobs::goHome, no = "")
            }
        }
    }
}
