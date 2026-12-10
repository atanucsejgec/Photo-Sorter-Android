package com.atanu.photosorter.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Settings(
    val lastFolder: String = "",
    val includeSubfolders: Boolean = false,
    val eventGapHours: Int = 6,
    val eventMinFiles: Int = 10,
    /** Preview's target folders, absolute paths. */
    val previewFolders: List<String> = emptyList(),
)

/** The owner's settings, kept as JSON in the app's own storage. A file that
 * can't be read gives the defaults. */
class SettingsStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    var value: Settings = load()
        private set

    private fun load(): Settings = try {
        json.decodeFromString(Settings.serializer(), file.readText())
    } catch (e: Exception) {
        Settings()
    }

    fun update(change: (Settings) -> Settings) {
        value = change(value)
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(Settings.serializer(), value))
            tmp.renameTo(file)
        } catch (e: Exception) {
            // The settings are a convenience: a failed save loses only that.
        }
    }
}
