package com.atanu.photosorter.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private fun openAllFilesSetting(context: Context) {
    val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.parse("package:${context.packageName}"))
    try {
        context.startActivity(own)
    } catch (e: Exception) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

/** Shown until the owner has allowed "All files access". */
@Composable
fun PermissionScreen() {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically)) {
        Heading("Photo Sorter needs to reach your files")
        Muted("To move photos and videos into folders, the app needs \"All files access\". " +
            "Nothing leaves the phone: the app has no internet access.")
        Muted("On the next screen, switch on \"Allow access to manage all files\", then come back.")
        PrimaryButton("Open the setting", { openAllFilesSetting(context) })
    }
}
