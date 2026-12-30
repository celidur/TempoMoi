package com.celidur.tempomoi

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat

data class AlertAccess(val notifications: Boolean, val exact: Boolean, val alarms: Boolean)

enum class PermissionStep { NOTIFICATIONS, EXACT_ALARMS, ALARMS }

/** Demande les autorisations après l'enregistrement d'un rappel, jamais au lancement. */
@Composable
fun AlertPermissions(step: PermissionStep?, model: AppViewModel) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(RequestPermission()) { model.onNotificationsAnswered() }

    LaunchedEffect(step) {
        if (step != PermissionStep.NOTIFICATIONS) return@LaunchedEffect
        // L'étape finit avant la demande : une rotation ne doit pas la relancer.
        model.endPermissionStep()
        val missing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (missing) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else model.onNotificationsAnswered()
    }

    if (step == PermissionStep.EXACT_ALARMS || step == PermissionStep.ALARMS) {
        val alarm = step == PermissionStep.ALARMS
        val openSettings = rememberSettingsLauncher()
        AlertDialog(
            model::endPermissionStep,
            confirmButton = {
                TextButton({
                    model.endPermissionStep()
                    openSettings(SettingsPage.EXACT_ALARMS)
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton(model::endPermissionStep) { Text(stringResource(R.string.no_thanks)) } },
            title = { Text(stringResource(if (alarm) R.string.alarm_title else R.string.exact_title)) },
            text = { Text(stringResource(if (alarm) R.string.alarm_permission_text else R.string.exact_text)) },
        )
    }
}
