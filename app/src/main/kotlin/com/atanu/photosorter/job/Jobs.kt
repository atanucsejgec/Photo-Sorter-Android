package com.atanu.photosorter.job

import android.content.Context
import androidx.core.content.ContextCompat
import com.atanu.photosorter.core.Cities
import com.atanu.photosorter.core.DateReader
import com.atanu.photosorter.core.DateSource
import com.atanu.photosorter.core.Event
import com.atanu.photosorter.core.PhotoInfoReader
import com.atanu.photosorter.core.PreviewSession
import com.atanu.photosorter.core.findEvents
import com.atanu.photosorter.core.planEvents
import com.atanu.photosorter.core.prepareAllDatesPlan
import com.atanu.photosorter.core.prepareCameraPlan
import com.atanu.photosorter.core.prepareExtensionPlan
import com.atanu.photosorter.core.prepareLocationPlan
import com.atanu.photosorter.core.prepareTypePlan
import com.atanu.photosorter.core.previewFiles
import com.atanu.photosorter.data.SettingsStore
import com.atanu.photosorter.core.DateScan
import com.atanu.photosorter.core.FolderMissing
import com.atanu.photosorter.core.Plan
import com.atanu.photosorter.core.RunJournal
import com.atanu.photosorter.core.UndoBlocked
import com.atanu.photosorter.core.UndoResult
import com.atanu.photosorter.core.absPath
import com.atanu.photosorter.core.busyDays
import com.atanu.photosorter.core.execute
import com.atanu.photosorter.core.loadAllRuns
import com.atanu.photosorter.core.loadMoves
import com.atanu.photosorter.core.planDate
import com.atanu.photosorter.core.prepareDateScan
import com.atanu.photosorter.core.undoRun
import com.atanu.photosorter.data.Gallery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/** Where the one sort being set up or run is. The screens show this. */
sealed interface JobState {
    /** Nothing under way: Home. */
    data object Idle : JobState

    /** Slow work: text, and done of total (total 0 while it is not known). */
    data class Working(val text: String, val done: Int = 0, val total: Int = 0,
                       val stopping: Boolean = false) : JobState

    /** Date mode found busy days the owner may name. */
    data class BusyDays(val scan: DateScan, val days: Map<LocalDate, List<String>>,
                        val includeSubfolders: Boolean) : JobState

    /** The plan, shown before anything moves. */
    data class Summary(val root: File, val plan: Plan, val includeSubfolders: Boolean,
                       val heading: String, val lines: List<String>) : JobState

    /** Events mode found these: the owner names, merges, splits or skips them. */
    data class Events(val root: File, val includeSubfolders: Boolean, val events: List<Event>,
                      val leftOut: Int) : JobState

    /** Preview: the files to look at, and the session that moves them. */
    data class Preview(val session: PreviewSession, val files: List<String>) : JobState

    /** A run is over: what it did, and what an undo of it did. */
    data class Done(val root: File, val lines: List<String>, val runId: String?,
                    val canUndo: Boolean, val undoText: String = "") : JobState

    /** Something could not be done; then back to Idle. */
    data class Problem(val message: String) : JobState
}

/** What an undo did, in the words Done and History both use. */
fun undoSummary(result: UndoResult): String {
    val lines = ArrayList<String>()
    lines.add(when {
        result.failed.isNotEmpty() -> "Undo not finished: ${result.restored} files put back."
        result.restored == 0 && result.removed > 0 -> "Undo complete."
        else -> "Undo complete: ${result.restored} files put back."
    })
    if (result.removed > 0) lines.add("${result.removed} files the run made were removed.")
    if (result.renamed.isNotEmpty()) {
        lines.add("${result.renamed.size} files were put back under a new name because the " +
            "original name was taken.")
    }
    if (result.missing.isNotEmpty()) {
        lines.add("${result.missing.size} files were moved or deleted after the sort, so they " +
            "were left where they are.")
    }
    if (result.failed.isNotEmpty()) {
        lines.add("${result.failed.size} files couldn't be put back yet. Press Undo again.")
    }
    return lines.joinToString("\n")
}

/** Why an undo could not start, in the owner's words. */
fun undoProblem(e: Exception): String = when (e) {
    is UndoBlocked -> "Undo the newer sort first: " + e.blocking.joinToString { it.runId }
    is FolderMissing -> "The folder is not there: ${e.root}"
    else -> "Could not undo: ${e.message ?: e.javaClass.simpleName}"
}

/** Everything the modes read from a file through the platform. */
interface MediaReaders : DateReader, PhotoInfoReader

/** The names the modes are shown under. */
val MODE_LABELS: Map<String, String> = mapOf(
    "date" to "Date", "type" to "Type / source", "camera" to "Camera", "location" to "Location",
    "extension" to "Extension", "all_dates" to "Date (all files)", "events" to "Events",
    "preview" to "Preview", "duplicates" to "Duplicates", "repeated" to "Repeated shots",
    "bad" to "Bad photos", "compress" to "Compress", "strip" to "Remove info", "face" to "Face",
    "pick_faces" to "Pick faces", "no_people" to "No people",
)

/**
 * The one job at a time: a scan, a run or an undo, on a background thread.
 * While one runs, JobService keeps the app alive and shows its progress.
 */
class Jobs(
    private val context: Context,
    private val runsDir: () -> File,
    private val reader: MediaReaders,
    private val settings: SettingsStore,
) {
    private val dateReader: DateReader get() = reader
    private val cities: Cities by lazy { Cities.bundled() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelFlag = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)

    private val _state = MutableStateFlow<JobState>(JobState.Idle)
    val state: StateFlow<JobState> = _state

    /** Bumped after every run and undo, so History reads the records again. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    val running: Boolean get() = busy.get()

    private fun progress(text: String): (Int, Int) -> Unit {
        var last = 0L
        return { done, total ->
            val now = System.nanoTime()
            if (done == total || now - last > 100_000_000L) { // ten updates a second is plenty
                last = now
                _state.value = JobState.Working(text, done, total, cancelFlag.get())
            }
        }
    }

    /** Run work as the one job; false if another is running. */
    private fun start(firstText: String, work: () -> JobState): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        cancelFlag.set(false)
        _state.value = JobState.Working(firstText)
        ContextCompat.startForegroundService(context, JobService.intent(context))
        scope.launch {
            val next = try {
                work()
            } catch (e: Exception) {
                JobState.Problem(e.message ?: e.javaClass.simpleName)
            } finally {
                busy.set(false)
            }
            _state.value = next
            _changes.value += 1
        }
        return true
    }

    fun cancel() {
        cancelFlag.set(true)
        (_state.value as? JobState.Working)?.let { _state.value = it.copy(stopping = true) }
    }

    /** Back to Home, the sort forgotten: nothing has moved. */
    fun goHome() {
        if (!busy.get()) _state.value = JobState.Idle
    }

    // ----- Date mode -------------------------------------------------------

    fun startDate(root: File, includeSubfolders: Boolean) = start("Checking files…") {
        val scan = prepareDateScan(root, includeSubfolders, dateReader,
            progress("Checking files…"), cancelFlag::get) ?: return@start JobState.Idle
        val days = busyDays(scan)
        if (days.isNotEmpty()) JobState.BusyDays(scan, days, includeSubfolders)
        else dateSummary(scan, includeSubfolders, emptyMap())
    }

    /** The busy days are named (or skipped): plan and show the summary. */
    fun planDateWith(scan: DateScan, includeSubfolders: Boolean, names: Map<LocalDate, String>) =
        start("Planning…") { dateSummary(scan, includeSubfolders, names) }

    private fun dateSummary(scan: DateScan, includeSubfolders: Boolean,
                            names: Map<LocalDate, String>): JobState {
        val plan = planDate(scan.root, scan.files, scan.dates, names)
        val lines = if (plan.moves.isEmpty()) listOf("Nothing to move.") + plan.summary else plan.summary
        return JobState.Summary(scan.root, plan, includeSubfolders, "Ready to sort by Date", lines)
    }

    // ----- The other plan modes ---------------------------------------------

    private fun summaryOf(root: File, plan: Plan?, includeSubfolders: Boolean): JobState {
        if (plan == null) return JobState.Idle
        val lines = if (plan.moves.isEmpty()) listOf("Nothing to move.") + plan.summary else plan.summary
        return JobState.Summary(root, plan, includeSubfolders, "Ready to sort by ${MODE_LABELS[plan.mode]}", lines)
    }

    /** Type / source, Camera, Location or Extension: scan, plan, summary. */
    fun startPlanMode(mode: String, root: File, includeSubfolders: Boolean) = start("Checking files…") {
        val p = progress("Checking files…")
        val plan = when (mode) {
            "type" -> prepareTypePlan(root, includeSubfolders, reader, p, cancelFlag::get)
            "camera" -> prepareCameraPlan(root, includeSubfolders, reader, p, cancelFlag::get)
            "location" -> {
                _state.value = JobState.Working("Loading the city list…")
                val list = cities
                prepareLocationPlan(root, includeSubfolders, reader, list, p, cancelFlag::get)
            }
            "extension" -> prepareExtensionPlan(root, includeSubfolders, p, cancelFlag::get)
            else -> throw IllegalArgumentException("No such mode: $mode")
        }
        summaryOf(root, plan, includeSubfolders)
    }

    fun startAllDates(root: File, includeSubfolders: Boolean, source: DateSource) = start("Checking files…") {
        summaryOf(root, prepareAllDatesPlan(root, includeSubfolders, source, dateReader,
            progress("Checking files…"), cancelFlag::get), includeSubfolders)
    }

    // ----- Events -----------------------------------------------------------

    fun startEvents(root: File, includeSubfolders: Boolean) = start("Checking files…") {
        val s = settings.value
        val (events, leftOut) = findEvents(root, includeSubfolders, s.eventGapHours, s.eventMinFiles,
            dateReader, progress("Checking files…"), cancelFlag::get) ?: return@start JobState.Idle
        if (events.isEmpty()) {
            JobState.Summary(root, Plan("events", emptyList(), emptyList()), includeSubfolders,
                "No events found", listOf("No run of ${s.eventMinFiles} or more files taken within " +
                    "${s.eventGapHours} hours of each other.", "You can change both numbers in Settings."))
        } else {
            JobState.Events(root, includeSubfolders, events, leftOut)
        }
    }

    /** The events as the owner left them: plan and show the summary. */
    fun planEventsWith(state: JobState.Events, events: List<Event>, names: List<String>, skipped: Set<Int>) {
        val leftOut = state.leftOut // merging and splitting keep every file in some event
        val plan = planEvents(state.root, events, names, skipped, leftOut)
        _state.value = summaryOf(state.root, plan, state.includeSubfolders)
    }

    // ----- Preview ----------------------------------------------------------

    fun startPreview(root: File, includeSubfolders: Boolean) = start("Listing files…") {
        val slots = settings.value.previewFolders.map(::File)
        val files = previewFiles(root, includeSubfolders, slots, cancelFlag::get)
        if (cancelFlag.get()) return@start JobState.Idle
        if (files.isEmpty()) {
            JobState.Summary(root, Plan("preview", emptyList(), emptyList()), includeSubfolders,
                "Nothing to preview", listOf("No files left to look at in this folder."))
        } else {
            JobState.Preview(PreviewSession(root, runsDir(), includeSubfolders), files)
        }
    }

    /** End the Preview: Done with its run, or Home if nothing moved. */
    fun finishPreview(preview: JobState.Preview) {
        val session = preview.session
        scope.launch {
            val moved = session.moved
            val (notNeeded, others) = session.counts()
            val runId = try {
                session.finish()
            } catch (e: Exception) {
                null
            }
            if (runId == null) {
                _state.value = JobState.Idle
            } else {
                refreshGallery(session.root, runId)
                val lines = ArrayList<String>()
                if (moved.isEmpty()) lines.add("Every file was put back.")
                if (others > 0) lines.add("Moved $others files to your folders.")
                if (notNeeded > 0) lines.add("Moved $notNeeded files to Not needed.")
                _state.value = JobState.Done(session.root, lines, runId, canUndo = moved.isNotEmpty())
            }
            _changes.value += 1
        }
    }

    // ----- Go and Undo -----------------------------------------------------

    fun go(summary: JobState.Summary) {
        val plan = summary.plan
        if (plan.moves.isEmpty()) return
        start("Moving…") {
            val root = summary.root
            val journal = RunJournal.create(runsDir(), root, plan.mode, summary.includeSubfolders,
                plan.moves.size)
            try {
                val result = execute(root, plan, journal, progress("Moving…"), cancelFlag::get)
                refreshGallery(root, journal.runId)
                val lines = ArrayList<String>()
                lines.add("Moved ${result.moved} files.")
                if (result.skipped.isNotEmpty()) {
                    lines.add("Skipped ${result.skipped.size} files that were no longer there.")
                }
                if (result.cancelled) lines.add("Cancelled — the files moved so far can be undone.")
                JobState.Done(root, lines, journal.runId, canUndo = result.moved > 0)
            } catch (e: Exception) {
                // Some files may have moved before the error; the journal has them.
                refreshGallery(root, journal.runId)
                JobState.Done(root, listOf("The sort stopped because of a problem:",
                    e.message ?: e.javaClass.simpleName, "The files moved so far can be undone."),
                    journal.runId, canUndo = true)
            }
        }
    }

    /** Undo the run the Done screen shows. */
    fun undoDone(done: JobState.Done) {
        val runId = done.runId ?: return
        start("Putting files back…") {
            try {
                val result = undoRun(runsDir(), runId, progress("Putting files back…"))
                refreshGallery(done.root, runId)
                done.copy(canUndo = result.failed.isNotEmpty(), undoText = undoSummary(result))
            } catch (e: Exception) {
                done.copy(undoText = undoProblem(e))
            }
        }
    }

    /** Undo a run from History; report through onResult (on a background thread). */
    fun undoFromHistory(runId: String, onResult: (String) -> Unit) = start("Putting files back…") {
        val text = try {
            val root = loadAllRuns(runsDir()).first { it.runId == runId }.root
            val result = undoRun(runsDir(), runId, progress("Putting files back…"))
            refreshGallery(root, runId)
            undoSummary(result)
        } catch (e: Exception) {
            undoProblem(e)
        }
        onResult(text)
        JobState.Idle
    }

    private fun refreshGallery(root: File, runId: String) {
        try {
            val paths = loadMoves(runsDir(), runId).flatMap {
                listOf(absPath(root, it.src).path, absPath(root, it.dst).path)
            }
            Gallery.refresh(context, paths)
        } catch (e: Exception) {
            // The files are where they should be; the gallery catches up on its own.
        }
    }
}
