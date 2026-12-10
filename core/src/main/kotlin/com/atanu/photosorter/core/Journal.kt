package com.atanu.photosorter.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/*
 * The undo record of a run, kept in one runs folder for every sorted folder.
 *
 * Each run has two files:
 *
 * - "<run_id>.jsonl": append-only, one JSON object per line, flushed and
 *   synced to disk after every line. A move is recorded ("move") before it
 *   happens and marked ("done") after, so a run that was killed or cancelled
 *   can still be undone. A file the run itself makes is recorded ("made",
 *   with its size) before it is put in place; undo removes it, if it still
 *   has that size. Folders made and removed are recorded too ("mkdir",
 *   "rmdir").
 * - "<run_id>.json": the run's metadata, rewritten atomically.
 *
 * The metadata's "root" is the sorted folder's absolute path. Move paths are
 * POSIX strings relative to root; an absolute one (a move to a folder outside
 * root) is left as it is by absPath.
 */

private val json = Json { ignoreUnknownKeys = true }
private val RUN_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

const val STATUS_RUNNING = "running"
const val STATUS_DONE = "done"
const val STATUS_CANCELLED = "cancelled"
const val STATUS_FAILED = "failed"

/** Where a recorded path p is: p itself when it is absolute, else root/p. */
fun absPath(root: File, p: String): File = if (p.startsWith("/")) File(p) else File(root, p)

/** Replace file atomically: temp file, sync, rename. */
private fun writeAtomically(file: File, text: String) {
    val tmp = File(file.parentFile, ".${file.name}.tmp")
    FileOutputStream(tmp).use { out ->
        out.write(text.toByteArray(Charsets.UTF_8))
        out.flush()
        out.fd.sync()
    }
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE)
}

/** Writes the undo record of one run. Make it with RunJournal.create. */
class RunJournal private constructor(
    private val metaFile: File,
    val runId: String,
    private var meta: JsonObject,
    private val log: FileOutputStream,
) {
    private var nextI = 0
    private val done = HashSet<Int>()
    private var made = 0
    private var closed = false

    private fun append(entry: JsonObject) {
        log.write((entry.toString() + "\n").toByteArray(Charsets.UTF_8))
        log.flush()
        log.fd.sync()
    }

    /** Record a move about to happen; return its index for recordDone. */
    fun recordIntent(src: String, dst: String): Int {
        val i = nextI
        append(buildJsonObject { put("op", "move"); put("i", i); put("src", src); put("dst", dst) })
        nextI += 1
        return i
    }

    fun recordDone(i: Int) {
        append(buildJsonObject { put("op", "done"); put("i", i) })
        done.add(i)
    }

    /** Record a file of size bytes the run is about to put at rel. */
    fun recordMade(rel: String, size: Long) {
        append(buildJsonObject { put("op", "made"); put("path", rel); put("size", size) })
        made += 1
    }

    fun recordDirCreated(rel: String) = append(buildJsonObject { put("op", "mkdir"); put("path", rel) })

    fun recordDirRemoved(rel: String) = append(buildJsonObject { put("op", "rmdir"); put("path", rel) })

    fun finish(status: String) {
        if (!closed) {
            log.close()
            closed = true
        }
        meta = JsonObject(meta + mapOf(
            "finished" to JsonPrimitive(Instant.now().toString()),
            "status" to JsonPrimitive(status),
            // A run that only makes files counts those.
            "moved" to JsonPrimitive(maxOf(done.size, made)),
        ))
        writeAtomically(metaFile, meta.toString())
    }

    companion object {
        fun create(runsDir: File, root: File, mode: String, includeSubfolders: Boolean,
                   planned: Int): RunJournal {
            if (!runsDir.isDirectory && !runsDir.mkdirs() && !runsDir.isDirectory) {
                throw IOException("Can't make the folder for undo records: $runsDir")
            }
            val base = "${LocalDateTime.now().format(RUN_STAMP)}-$mode"
            var runId = base
            var n = 1
            var logFile: File
            while (true) {
                logFile = File(runsDir, "$runId.jsonl")
                if (!File(runsDir, "$runId.json").exists() && logFile.createNewFile()) break
                n += 1
                runId = "$base-$n"
            }
            val meta = buildJsonObject {
                put("run_id", runId)
                put("root", root.absoluteFile.normalize().path)
                put("mode", mode)
                put("started", Instant.now().toString())
                put("finished", null as String?)
                put("status", STATUS_RUNNING)
                put("include_subfolders", includeSubfolders)
                put("planned", planned)
                put("moved", 0)
                put("undone", false)
            }
            val metaFile = File(runsDir, "$runId.json")
            writeAtomically(metaFile, meta.toString())
            return RunJournal(metaFile, runId, meta, FileOutputStream(logFile, true))
        }
    }
}

data class RunInfo(
    val runId: String,
    val mode: String,
    val started: Instant,
    val status: String,
    val moved: Int,
    val undone: Boolean,
    val root: File,
)

data class JournalMove(val src: String, val dst: String, val done: Boolean)

private fun runInfo(file: File): RunInfo? = try {
    val meta = json.parseToJsonElement(file.readText()).jsonObject
    RunInfo(
        runId = meta.getValue("run_id").jsonPrimitive.content,
        mode = meta.getValue("mode").jsonPrimitive.content,
        started = Instant.parse(meta.getValue("started").jsonPrimitive.content),
        status = meta.getValue("status").jsonPrimitive.content,
        moved = meta.getValue("moved").jsonPrimitive.int,
        undone = meta.getValue("undone").jsonPrimitive.boolean,
        root = File(meta.getValue("root").jsonPrimitive.content),
    )
} catch (e: Exception) {
    null // an unreadable record is skipped
}

/** Every recorded run, newest first. Unreadable records are skipped. */
fun loadAllRuns(runsDir: File): List<RunInfo> =
    (runsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.startsWith(".") }
        ?: emptyArray())
        .mapNotNull(::runInfo)
        .sortedWith(compareByDescending<RunInfo> { it.started }.thenByDescending { it.runId })

/** The runs of the folder root, newest first. */
fun loadRuns(runsDir: File, root: File): List<RunInfo> {
    val wanted = root.absoluteFile.normalize()
    return loadAllRuns(runsDir).filter { it.root == wanted }
}

/** The run's .jsonl, parsed. A broken last line (killed mid-write) is
 * dropped; a broken line anywhere else throws. */
private fun entries(runsDir: File, runId: String): List<JsonObject> {
    val lines = File(runsDir, "$runId.jsonl").readLines()
    val result = ArrayList<JsonObject>()
    for ((n, line) in lines.withIndex()) {
        if (line.isBlank()) continue
        try {
            result.add(json.parseToJsonElement(line).jsonObject)
        } catch (e: Exception) {
            if (n == lines.size - 1) break
            throw IOException("The undo record $runId can't be read", e)
        }
    }
    return result
}

private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

/** The run's recorded moves in order, each marked done or not. */
fun loadMoves(runsDir: File, runId: String): List<JournalMove> {
    val all = entries(runsDir, runId)
    val done = all.filter { it.text("op") == "done" }.mapTo(HashSet()) { it.getValue("i").jsonPrimitive.int }
    return all.filter { it.text("op") == "move" }
        .map { JournalMove(it.text("src"), it.text("dst"), it.getValue("i").jsonPrimitive.int in done) }
}

/** (path, size) of each file the run made, in order. */
fun loadMade(runsDir: File, runId: String): List<Pair<String, Long>> =
    entries(runsDir, runId).filter { it.text("op") == "made" }
        .map { it.text("path") to it.getValue("size").jsonPrimitive.long }

/** (created, removed): the folders the run made and removed, in order. */
fun loadDirs(runsDir: File, runId: String): Pair<List<String>, List<String>> {
    val all = entries(runsDir, runId)
    return all.filter { it.text("op") == "mkdir" }.map { it.text("path") } to
        all.filter { it.text("op") == "rmdir" }.map { it.text("path") }
}

fun markUndone(runsDir: File, runId: String) {
    val file = File(runsDir, "$runId.json")
    val meta = json.parseToJsonElement(file.readText()).jsonObject
    writeAtomically(file, JsonObject(meta + ("undone" to JsonPrimitive(true))).toString())
}

/** Remove a run's record: it can no longer be undone. */
fun forgetRun(runsDir: File, runId: String) {
    File(runsDir, "$runId.json").delete()
    File(runsDir, "$runId.jsonl").delete()
}
