package com.pt2vhf.meshanalyzer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

private const val OFFICIAL_APP = "com.geeksville.mesh"

internal fun Context.hasOfficialApp() = try {
    packageManager.getApplicationInfo(OFFICIAL_APP, 0).enabled
} catch (_: PackageManager.NameNotFoundException) {
    false
}

/** Opens the page of Android where the official app can be stopped, as no app may close another. Nothing without that app. */
@Composable
fun OfficialAppButton(onOpen: () -> Unit) {
    val context = LocalContext.current
    if (!remember { context.hasOfficialApp() }) return
    Text(stringResource(R.string.official_app_text), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = {
        onOpen()
        context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", OFFICIAL_APP, null)))
    }) { Text(stringResource(R.string.official_app_open)) }
}
