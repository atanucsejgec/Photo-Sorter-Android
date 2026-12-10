package com.atanu.photosorter.data

import android.content.Context
import android.media.MediaScannerConnection

/**
 * Tell the system's media index (which the gallery reads) about files that
 * moved: every old path, so its stale entry goes, and every new one.
 */
object Gallery {
    fun refresh(context: Context, paths: Collection<String>) {
        for (batch in paths.distinct().chunked(500)) {
            MediaScannerConnection.scanFile(context.applicationContext, batch.toTypedArray(), null, null)
        }
    }
}
