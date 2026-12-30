package com.celidur.tempomoi

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import uniffi.tempomoi_ffi.ImportSummary
import uniffi.tempomoi_ffi.ListSummary
import uniffi.tempomoi_ffi.Store
import uniffi.tempomoi_ffi.StoreException
import uniffi.tempomoi_ffi.Today

/** Relie les échéances du cœur Rust aux alarmes et aux notifications d'Android. À appeler dans `Storage.run`. */
class Reminders(private val app: Application, private val ringer: Ringer) {
    private val alarms = app.getSystemService<AlarmManager>()!!
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val notifications = NotificationManagerCompat.from(app)

    /** Les tests avancent l'heure sans attendre. */
    @VisibleForTesting
    var clock: () -> Long = System::currentTimeMillis

    /** Instant jusqu'auquel les alertes ont été montrées. Hors sauvegarde : il ne vaut que pour ce téléphone. */
    private val shownThrough by lazy { File(app.noBackupFilesDir, "alerts_shown_through") }

    /** Alarmes déjà posées par ce processus, pour ne pas les reposer à chaque case cochée. */
    private var scheduled: Pair<List<Slot>, Boolean>? = null

    /** `rings` : au moins un des rappels de cet instant est une alarme. */
    private data class Slot(val at: Long, val rings: Boolean)

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Prévient l'écran ouvert qu'une alerte ou un bouton de notification a changé quelque chose. */
    val changes = _changes.asSharedFlow()

    val notificationsAllowed: Boolean
        get() = channelAllowed(CHANNEL)

    /** Sans l'heure exacte, une alarme n'est qu'une notification. */
    val alarmsAllowed: Boolean
        get() = exactAllowed && channelAllowed(ALARM_CHANNEL)

    private fun channelAllowed(id: String) = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannelCompat(id)?.importance != NotificationManagerCompat.IMPORTANCE_NONE

    val exactAllowed: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    /** L'heure exacte ne se demande d'elle-même qu'une fois ; l'écran de rappel la propose toujours. */
    var exactAsked: Boolean
        get() = settings.getBoolean("exactAsked", false)
        set(value) = settings.edit { putBoolean("exactAsked", value) }

    /** Demandé séparément : une alarme a plus besoin de cette autorisation qu'un simple rappel. */
    var alarmAsked: Boolean
        get() = settings.getBoolean("alarmAsked", false)
        set(value) = settings.edit { putBoolean("alarmAsked", value) }

    /**
     * Montre les alertes échues, puis programme les suivantes. Une alarme ne transporte rien : elle ne fait
     * que rappeler cette fonction. Une alerte retardée, ou échue téléphone éteint, est donc rattrapée ici.
     */
    fun refresh(store: Store) {
        catchUp(store)
        try {
            silenceAnswered(store)
            val next = store.upcomingAlerts(TimeZone.getDefault().id, clock(), ALARM_LIMIT.toUInt())
            schedule(next.groupBy(Alert::atMillis).map { (at, alerts) -> Slot(at, alerts.any(Alert::alarm)) })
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
                .values
                // Les alarmes en dernier : le son d'une autre notification pourrait couper le leur.
                .sortedBy(Alert::alarm)
                .forEach { show(it, now) }
            shownThrough.writeText(now.toString())
            store.resetRoutines(zone, now)
        } catch (e: StoreException) {
            Log.e(TAG, "Remise à zéro impossible", e)
        } catch (e: IOException) {
            Log.e(TAG, "Remise à zéro impossible", e)
        }
    }

    /** Ajoute un fichier exporté. Ses alertes déjà passées ne sonnent pas : elles attendent dans « En retard ». */
    fun import(store: Store, text: String): ImportSummary {
        // Les alertes de ce téléphone doivent encore être montrées avant.
        catchUp(store)
        val summary = store.importBackup(text)
        shownThrough.writeText(clock().toString())
        refresh(store)
        return summary
    }

    fun hasAlarm(store: Store): Boolean = store.upcomingAlerts(zone, clock(), CATCH_UP_LIMIT).any(Alert::alarm)

    /** Prochaine échéance de chaque liste et de chaque élément, rangée par identifiant. */
    fun nextDue(store: Store, lists: List<ListSummary>): Map<String, Due> {
        val zone = TimeZone.getDefault().id
        val now = clock()
        return try {
            lists.flatMap { store.nextAlerts(it.id, zone, now) }.associate {
                (it.itemId ?: it.listId) to Due(it.atMillis, it.alarm)
            }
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

    /** Coupe les alarmes dont le rappel a été coché, supprimé ou changé ailleurs que dans la notification. */
    private fun silenceAnswered(store: Store) {
        val insistent = notifications.activeNotifications
            .filter { it.notification.channelId == FALLBACK_CHANNEL }
            .mapNotNull { it.tag }
        val ringing = ringer.tags + insistent
        if (ringing.isEmpty()) return
        val waiting = store.today(zone, clock()).late.filter(Alert::alarm).map { tag(it.reminderId, "") }
        ringing.filter { tag -> waiting.none(tag::startsWith) }.forEach(::dismissTag)
    }

    /** Retire les notifications d'un rappel supprimé ou remplacé : leurs boutons n'agiraient plus. */
    fun dismiss(reminderId: String) = (ringer.tags + notifications.activeNotifications.mapNotNull { it.tag })
        .filter { it.startsWith(tag(reminderId, "")) }
        .forEach(::dismissTag)

    fun dismiss(reminderId: String, occurrence: String) = dismissTag(tag(reminderId, occurrence))

    private fun dismissTag(tag: String) {
        ringer.stop(tag)
        notifications.cancel(tag, NOTIFICATION_ID)
    }

    private fun tag(reminderId: String, occurrence: String) = "$reminderId/$occurrence"

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    /** Chaque alarme occupe une place numérotée : reprogrammer remplace les anciennes, puis vide le reste. */
    @SuppressLint("MissingPermission")
    private fun schedule(slots: List<Slot>) {
        val exact = exactAllowed
        if (scheduled == slots to exact) return
        for (slot in 0 until ALARM_LIMIT) {
            val next = slots.getOrNull(slot)
            if (next == null) {
                alarm(slot, PendingIntent.FLAG_NO_CREATE)?.let {
                    alarms.cancel(it)
                    it.cancel()
                }
                continue
            }
            val intent = alarm(slot, PendingIntent.FLAG_UPDATE_CURRENT)!!
            when {
                // Android affiche alors un réveil, et n'attend pas la fin d'une veille profonde.
                exact && next.rings -> alarms.setAlarmClock(AlarmManager.AlarmClockInfo(next.at, openApp()), intent)
                exact -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, intent)
                else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, intent)
            }
        }
        scheduled = slots to exact
    }

    /** Prévient à la fin d'une séance de concentration, ou plus du tout si `at` est `null`. */
    @SuppressLint("MissingPermission")
    fun scheduleFocusEnd(at: Long?) {
        val intent = PendingIntent.getBroadcast(
            app,
            0,
            Intent(app, AlertReceiver::class.java).setAction(AlertReceiver.FOCUS_END),
            IMMUTABLE,
        )
        when {
            at == null -> alarms.cancel(intent)
            exactAllowed -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    @SuppressLint("MissingPermission")
    fun showFocusEnd() {
        if (!notificationsAllowed) return
        createChannels()
        val notification = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setColor(app.getColor(R.color.launcher_background))
            .setContentTitle(app.getString(R.string.focus_ended))
            .setContentText(app.getString(R.string.focus_ended_text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        notifications.notify(FOCUS_TAG, NOTIFICATION_ID, notification)
    }

    private fun alarm(slot: Int, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        app,
        slot,
        Intent(app, AlertReceiver::class.java).setAction(AlertReceiver.ALARM),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Ouvre l'app quand on touche la prochaine alarme dans l'horloge du téléphone. */
    private fun openApp() = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), IMMUTABLE)

    @SuppressLint("MissingPermission")
    private fun show(alert: Alert, now: Long) {
        createChannels()
        val timeLeft = alert.atMillis + RINGING - now
        val rings = alert.alarm && timeLeft > 0 && alarmsAllowed
        val tag = tag(alert.reminderId, alert.occurrence)
        if (rings) ringer.start(
            tag,
            RingingAlarm(
                ringing = notification(alert, ALARM_CHANNEL)
                    // Depuis Android 14, balayer cette notification n'arrête pas le service.
                    .setDeleteIntent(button(alert, AlertReceiver.STOP))
                    .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                    .setOnlyAlertOnce(true)
                    .build(),
                insistent = notification(alert, FALLBACK_CHANNEL).setTimeoutAfter(timeLeft).build()
                    .apply { flags = flags or Notification.FLAG_INSISTENT },
                missed = notification(alert, CHANNEL).setSilent(true).build(),
            ),
            timeLeft,
        ) else if (notificationsAllowed) notifications.notify(tag, NOTIFICATION_ID, notification(alert, CHANNEL).build())
    }

    private fun notification(alert: Alert, channel: String): NotificationCompat.Builder {
        val rings = channel != CHANNEL
        val open = Intent(app, MainActivity::class.java)
            .setData(uri(alert))
            .putExtra(MainActivity.LIST_ID, alert.listId)
            .putExtra(AlertReceiver.REMINDER_ID, alert.reminderId)
            .putExtra(AlertReceiver.OCCURRENCE, alert.occurrence)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val builder = NotificationCompat.Builder(app, channel)
            .setSmallIcon(if (rings) R.drawable.ic_alarm else R.drawable.ic_bell)
            .setColor(app.getColor(R.color.launcher_background))
            .setContentTitle(alert.itemText ?: alert.listName)
            .setContentText(if (alert.itemText != null) alert.listName else app.getString(R.string.alert_text))
            .setCategory(if (rings) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(alert.atMillis)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, IMMUTABLE))
            .addAction(0, app.getString(R.string.alert_done), button(alert, AlertReceiver.COMPLETE))
            .addAction(0, app.getString(R.string.alert_later), button(alert, AlertReceiver.SNOOZE))
        if (rings) builder.addAction(0, app.getString(R.string.alert_stop), button(alert, AlertReceiver.STOP))
        return builder
    }

    /** Pour un service démarré après l'arrêt de son alarme, le temps qu'il se ferme. */
    fun emptyAlarm(): Notification {
        createChannels()
        return NotificationCompat.Builder(app, ALARM_CHANNEL).setSmallIcon(R.drawable.ic_alarm).build()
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

    private fun createChannels() = notifications.createNotificationChannelsCompat(
        listOf(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(app.getString(R.string.reminders))
                .build(),
            // Muet : c'est le service qui joue la sonnerie.
            NotificationChannelCompat.Builder(ALARM_CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(app.getString(R.string.alarms))
                .setSound(null, AlarmService.ALARM_AUDIO)
                .setVibrationEnabled(false)
                .build(),
            NotificationChannelCompat.Builder(FALLBACK_CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(app.getString(R.string.alarms_fallback))
                .setSound(
                    // Cette adresse suit la sonnerie d'alarme choisie dans le téléphone.
                    Settings.System.DEFAULT_ALARM_ALERT_URI,
                    AlarmService.ALARM_AUDIO,
                )
                .setVibrationEnabled(true)
                .setVibrationPattern(VIBRATION)
                .build(),
        ),
    )

    private fun readShownThrough(): Long? =
        if (shownThrough.exists()) shownThrough.readText().toLongOrNull() else null

    companion object {
        const val CHANNEL = "reminders"
        const val ALARM_CHANNEL = "ringing"
        const val FALLBACK_CHANNEL = "alarms"
        val VIBRATION = longArrayOf(0, 800, 800)
        const val ALARM_LIMIT = 60
        val SNOOZE = 30.minutes
        const val NOTIFICATION_ID = 1
        private const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private const val TAG = "Reminders"
        const val FOCUS_TAG = "focus"
        private const val CATCH_UP_LIMIT = 1_000u
        private val RINGING = 10.minutes.inWholeMilliseconds
        private val CATCH_UP = 7.days.inWholeMilliseconds
    }
}
