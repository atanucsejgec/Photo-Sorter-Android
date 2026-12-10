package com.atanu.photosorter

import android.app.Application
import android.os.Environment
import com.atanu.photosorter.data.MediaReader
import com.atanu.photosorter.data.SettingsStore
import com.atanu.photosorter.job.Jobs
import java.io.File

/**
 * The app's few long-lived objects, made once.
 *
 * The undo records live in a hidden folder on shared storage, so that
 * reinstalling the app does not throw the owner's Undo away.
 */
class App : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var jobs: Jobs
        private set

    val runsDir: File
        get() = File(Environment.getExternalStorageDirectory(), ".PhotoSorter/runs")

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(File(filesDir, "settings.json"))
        jobs = Jobs(this, { runsDir }, MediaReader(), settings)
    }
}
