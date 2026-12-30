package com.celidur.tempomoi

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import java.io.File
import java.io.IOException
import java.util.TimeZone
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import uniffi.tempomoi_ffi.Alert
import uniffi.tempomoi_ffi.Game
import uniffi.tempomoi_ffi.ListSummary
import uniffi.tempomoi_ffi.Store
import uniffi.tempomoi_ffi.StoreException
import uniffi.tempomoi_ffi.Today

/** Relie les échéances du cœur Rust aux alarmes et aux notifications d'Android. À appeler dans `Storage.run`. */
class Reminders(private val app: Application) {
    private val alarms = app.getSystemService<AlarmManager>()!!
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val notifications = NotificationManagerCompat.from(app)

    /** Les tests avancent l'heure sans attendre. */
    @VisibleForTesting
    var clock: () -> Long = System::currentTimeMillis

    /** Instant jusqu'auquel les alertes ont été montrées. Hors sauvegarde : il ne vaut que pour ce téléphone. */
    private val shownThrough = File(app.noBackupFilesDir, "alerts_shown_through")

    /** Alarmes déjà posées par ce processus, pour ne pas les reposer à chaque case cochée. */
    private var scheduled: Pair<List<Long>, Boolean>? = null

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Prévient l'écran ouvert qu'une alerte ou un bouton de notification a changé quelque chose. */
    val changes = _changes.asSharedFlow()

    val notificationsAllowed: Boolean
        get() = notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannelCompat(CHANNEL)?.importance != NotificationManagerCompat.IMPORTANCE_NONE

    val exactAllowed: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    /** L'heure exacte ne se demande d'elle-même qu'une fois ; l'écran de rappel la propose toujours. */
    var exactAsked: Boolean
        get() = settings.getBoolean("exactAsked", false)
        set(value) = settings.edit { putBoolean("exactAsked", value) }

    /**
     * Montre les alertes échues, puis programme les suivantes. Une alarme ne transporte rien : elle ne fait
     * que rappeler cette fonction. Une alerte retardée, ou échue téléphone éteint, est donc rattrapée ici.
     */
    fun refresh(store: Store) {
        catchUp(store)
        try {
            val next = store.upcomingAlerts(TimeZone.getDefault().id, clock(), ALARM_LIMIT.toUInt())
            schedule(next.map(Alert::atMillis).distinct())
        } catch (e: StoreException) {
            Log.e(TAG, "Alertes non programmées", e)
        }
    }

    /**
     * Montre les alertes échues, puis remet les routines à zéro. L'ordre compte : décoché trop tôt,
     * un élément fait hier avant l'heure de son rappel semblerait oublié.
     */
    fun catchUp(store: Store) {
        try {
            val now = clock()
            val since = (readShownThrough() ?: now).coerceIn(now - CATCH_UP, now)
            val zone = TimeZone.getDefault().id
            store.upcomingAlerts(zone, since, CATCH_UP_LIMIT)
                .filter { it.atMillis <= now }
                // Seulement la dernière échéance de chaque rappel, même après plusieurs échéances manquées.
                .associateBy(Alert::reminderId)
                .values.forEach(::show)
            shownThrough.writeText(now.toString())
            store.resetRoutines(zone, now)
        } catch (e: StoreException) {
            Log.e(TAG, "Remise à zéro impossible", e)
        } catch (e: IOException) {
            Log.e(TAG, "Remise à zéro impossible", e)
        }
    }

    /** Prochaine échéance de chaque liste et de chaque élément, rangée par identifiant. */
    fun nextDue(store: Store, lists: List<ListSummary>): Map<String, Due> {
        val zone = TimeZone.getDefault().id
        val now = clock()
        return try {
            lists.flatMap { store.nextAlerts(it.id, zone, now) }.associate { (it.itemId ?: it.listId) to Due(it.atMillis) }
        } catch (e: StoreException.InvalidReminder) {
            // Fuseau inconnu du cœur : les listes doivent quand même s'afficher.
            Log.e(TAG, "Échéances illisibles", e)
            emptyMap()
        }
    }

    /** À lire après `catchUp`, pour que les cases des routines soient à jour. */
    val zone: String get() = TimeZone.getDefault().id

    fun game(store: Store): Game? =
        try {
            store.game(zone, clock())
        } catch (e: StoreException.InvalidReminder) {
            Log.e(TAG, "Partie illisible", e)
            null
        }

    fun today(store: Store): Today =
        try {
            store.today(TimeZone.getDefault().id, clock())
        } catch (e: StoreException.InvalidReminder) {
            Log.e(TAG, "Journée illisible", e)
            Today(emptyList(), emptyList(), emptyList())
        }

    fun complete(store: Store, reminderId: String, occurrence: String) =
        answer(store, reminderId, occurrence) { completeOccurrence(reminderId, occurrence) }

    fun snooze(store: Store, reminderId: String, occurrence: String) =
        answer(store, reminderId, occurrence) {
            snoozeOccurrence(reminderId, occurrence, snoozeEnd())
        }

    fun snoozeEnd(): Long = clock() + SNOOZE.inWholeMilliseconds

    private fun answer(store: Store, reminderId: String, occurrence: String, action: Store.() -> Unit) {
        try {
            store.action()
        } catch (_: StoreException.NotFound) {
            // Rappel supprimé entre-temps : il reste seulement à retirer sa notification.
        } catch (e: StoreException) {
            // La notification reste affichée, pour pouvoir réessayer.
            Log.e(TAG, "Réponse non enregistrée", e)
            return
        }
        dismiss(reminderId, occurrence)
        refresh(store)
    }

    /** Retire les notifications d'un rappel supprimé ou remplacé : leurs boutons n'agiraient plus. */
    fun dismiss(reminderId: String) = notifications.activeNotifications
        .filter { it.tag?.startsWith(tag(reminderId, "")) == true }
        .forEach { notifications.cancel(it.tag, it.id) }

    fun dismiss(reminderId: String, occurrence: String) =
        notifications.cancel(tag(reminderId, occurrence), NOTIFICATION_ID)

    private fun tag(reminderId: String, occurrence: String) = "$reminderId/$occurrence"

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    /** Chaque alarme occupe une place numérotée : reprogrammer remplace les anciennes, puis vide le reste. */
    @SuppressLint("MissingPermission")
    private fun schedule(times: List<Long>) {
        val exact = exactAllowed
        if (scheduled == times to exact) return
        for (slot in 0 until ALARM_LIMIT) {
            val at = times.getOrNull(slot)
            if (at == null) {
                alarm(slot, PendingIntent.FLAG_NO_CREATE)?.let {
                    alarms.cancel(it)
                    it.cancel()
                }
                continue
            }
            val intent = alarm(slot, PendingIntent.FLAG_UPDATE_CURRENT)!!
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
        scheduled = times to exact
    }

    private fun alarm(slot: Int, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        app,
        slot,
        Intent(app, AlertReceiver::class.java).setAction(AlertReceiver.ALARM),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )

    @SuppressLint("MissingPermission")
    private fun show(alert: Alert) {
        createChannel()
        if (!notificationsAllowed) return
        val open = Intent(app, MainActivity::class.java)
            .setData(uri(alert))
            .putExtra(MainActivity.LIST_ID, alert.listId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setColor(app.getColor(R.color.launcher_background))
            .setContentTitle(alert.itemText ?: alert.listName)
            .setContentText(if (alert.itemText != null) alert.listName else app.getString(R.string.alert_text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(alert.atMillis)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, IMMUTABLE))
            .addAction(0, app.getString(R.string.alert_done), button(alert, AlertReceiver.COMPLETE))
            .addAction(0, app.getString(R.string.alert_later), button(alert, AlertReceiver.SNOOZE))
            .build()
        notifications.notify(tag(alert.reminderId, alert.occurrence), NOTIFICATION_ID, notification)
    }

    private fun button(alert: Alert, action: String): PendingIntent {
        val intent = Intent(app, AlertReceiver::class.java)
            .setAction(action)
            .setData(uri(alert))
            .putExtra(AlertReceiver.REMINDER_ID, alert.reminderId)
            .putExtra(AlertReceiver.OCCURRENCE, alert.occurrence)
        return PendingIntent.getBroadcast(app, 0, intent, IMMUTABLE)
    }

    /** Android distingue deux intentions par leur adresse, pas par leur contenu. */
    private fun uri(alert: Alert) = Uri.fromParts("tempomoi", tag(alert.reminderId, alert.occurrence), null)

    private fun createChannel() = notifications.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(app.getString(R.string.reminders))
            .build(),
    )

    private fun readShownThrough(): Long? =
        if (shownThrough.exists()) shownThrough.readText().toLongOrNull() else null

    companion object {
        const val CHANNEL = "reminders"
        const val ALARM_LIMIT = 60
        val SNOOZE = 30.minutes
        private const val NOTIFICATION_ID = 1
        private const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private const val TAG = "Reminders"
        private const val CATCH_UP_LIMIT = 1_000u
        private val CATCH_UP = 7.days.inWholeMilliseconds
    }
}
