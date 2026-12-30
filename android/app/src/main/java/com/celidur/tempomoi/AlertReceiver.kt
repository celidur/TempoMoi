package com.celidur.tempomoi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch

/**
 * Reçoit les alarmes, les boutons des notifications, et les événements du système qui obligent
 * à reprogrammer : redémarrage, mise à jour, changement d'heure ou de fuseau, heure exacte autorisée.
 */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TempoMoiApp
        val reminderId = intent.getStringExtra(REMINDER_ID)
        val occurrence = intent.getStringExtra(OCCURRENCE)
        val pending = goAsync()
        app.scope.launch {
            try {
                if (intent.action == FOCUS_END) app.reminders.showFocusEnd()
                app.storage.run {
                    if (reminderId == null || occurrence == null) app.reminders.refresh(this)
                    else when (intent.action) {
                        COMPLETE -> app.reminders.complete(this, reminderId, occurrence)
                        SNOOZE -> app.reminders.snooze(this, reminderId, occurrence)
                        // Coupe le son sans rien cocher : le rappel reste en retard.
                        STOP -> app.reminders.dismiss(reminderId, occurrence)
                    }
                }
                app.reminders.notifyChanged()
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val ALARM = "com.celidur.tempomoi.ALARM"
        const val FOCUS_END = "com.celidur.tempomoi.FOCUS_END"
        const val COMPLETE = "com.celidur.tempomoi.COMPLETE"
        const val SNOOZE = "com.celidur.tempomoi.SNOOZE"
        const val STOP = "com.celidur.tempomoi.STOP"
        const val REMINDER_ID = "reminderId"
        const val OCCURRENCE = "occurrence"
    }
}
