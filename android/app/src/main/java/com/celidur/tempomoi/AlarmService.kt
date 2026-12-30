package com.celidur.tempomoi

import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import java.io.IOException

private const val TAG = "AlarmService"

/** Une alarme et ses trois notifications possibles. */
class RingingAlarm(
    /** Pendant que le service joue la sonnerie. */
    val ringing: Notification,
    /** Si le service ne peut pas démarrer : Android répète lui-même le son. */
    val insistent: Notification,
    /** Sans son, une fois la sonnerie finie sans réponse. */
    val missed: Notification,
)

/** Alarmes en cours. Plusieurs peuvent sonner ensemble : le son ne s'arrête qu'avec la dernière. */
@SuppressLint("MissingPermission")
class Ringer(private val app: Application) {
    private val notifications = NotificationManagerCompat.from(app)
    private val main = Handler(Looper.getMainLooper())
    private val alarms = LinkedHashMap<String, RingingAlarm>()

    /** Renseigné tant que le service existe. */
    private var service: AlarmService? = null

    val tags: Set<String> @Synchronized get() = alarms.keys.toSet()

    /** Première alarme en cours, que le service doit porter, puis les autres. */
    @Synchronized
    fun current(): List<Pair<Int, Notification>> = alarms.map { (tag, alarm) -> id(tag) to alarm.ringing }

    @Synchronized
    fun start(tag: String, alarm: RingingAlarm, timeLeft: Long) {
        alarms[tag] = alarm
        // Android compare ce jeton par référence : l'alarme elle-même, pas son étiquette.
        main.postAtTime({ finish(tag) }, alarm, SystemClock.uptimeMillis() + timeLeft)
        if (service == null) launch() else main.post { service?.update() }
    }

    private fun launch() {
        try {
            ContextCompat.startForegroundService(app, Intent(app, AlarmService::class.java))
        } catch (e: IllegalStateException) {
            fallBack(e)
        } catch (e: SecurityException) {
            fallBack(e)
        }
    }

    @Synchronized
    fun stop(tag: String) {
        val alarm = alarms.remove(tag) ?: return
        main.removeCallbacksAndMessages(alarm)
        notifications.cancel(id(tag))
        main.post { service?.update() }
    }

    @Synchronized
    private fun finish(tag: String) {
        val alarm = alarms[tag] ?: return
        stop(tag)
        notifications.notify(tag, Reminders.NOTIFICATION_ID, alarm.missed)
    }

    /** Le service a été refusé : mieux vaut une notification insistante que le silence. */
    @Synchronized
    fun fallBack(cause: Exception) {
        Log.e(TAG, "Service refusé", cause)
        alarms.toMap().forEach { (tag, alarm) ->
            stop(tag)
            notifications.notify(tag, Reminders.NOTIFICATION_ID, alarm.insistent)
        }
    }

    @Synchronized
    fun attach(service: AlarmService?) {
        this.service = service
        // Une alarme est arrivée pendant que le service se fermait.
        if (service == null && alarms.isNotEmpty()) launch()
    }

    /** Un service ne peut porter qu'une notification sans étiquette : chaque alarme a donc son numéro. */
    private fun id(tag: String) = tag.hashCode().let { if (it == 0) 1 else it }
}

/**
 * Joue la sonnerie des alarmes de [Ringer]. Une notification seule ne suffit pas :
 * le son de n'importe quel message reçu pendant l'alarme pourrait couper le sien.
 */
class AlarmService : Service() {
    private val ringer by lazy { (application as TempoMoiApp).ringer }
    private val audio by lazy { getSystemService<AudioManager>()!! }
    private val vibrator by lazy { getSystemService<Vibrator>()!! }
    private var wakeLock: PowerManager.WakeLock? = null
    private var player: MediaPlayer? = null
    private var sounding = false
    private var lastStart = 0

    /** Dernière notification portée : Android en exige une, même si l'alarme est déjà arrêtée. */
    private var carried: Pair<Int, Notification>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ringer.attach(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        update()
        return START_NOT_STICKY
    }

    fun update() {
        val alarms = ringer.current()
        if (alarms.isEmpty()) {
            if (carried == null) carry(NO_ALARM to (application as TempoMoiApp).reminders.emptyAlarm())
            silence()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            carried = null
            // Sans effet si une nouvelle alarme vient d'être demandée.
            stopSelf(lastStart)
            return
        }
        if (!carry(alarms.first())) return
        @SuppressLint("MissingPermission")
        alarms.drop(1).forEach { (id, notification) -> NotificationManagerCompat.from(this).notify(id, notification) }
        sound()
    }

    @SuppressLint("InlinedApi") // ServiceCompat ignore le type avant Android 14.
    private fun carry(notification: Pair<Int, Notification>): Boolean {
        if (carried?.first == notification.first) return true
        try {
            ServiceCompat.startForeground(
                this,
                notification.first,
                notification.second,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
            )
        } catch (e: IllegalStateException) {
            return refused(e)
        } catch (e: SecurityException) {
            return refused(e)
        }
        carried = notification
        return true
    }

    private fun refused(cause: Exception): Boolean {
        ringer.fallBack(cause)
        stopSelf(lastStart)
        return false
    }

    private fun sound() {
        if (sounding) return
        sounding = true
        // Garde aussi le processeur éveillé pour arrêter la sonnerie à temps.
        wakeLock = getSystemService<PowerManager>()!!
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tempomoi:alarm")
            .apply { acquire(MAX_WAKE) }
        audio.requestAudioFocus(focus)
        player = sounds().firstNotNullOfOrNull(::play)
        @Suppress("DEPRECATION") // La version récente demande Android 13.
        vibrator.vibrate(VibrationEffect.createWaveform(Reminders.VIBRATION, 0), ALARM_AUDIO)
    }

    /** La sonnerie d'alarme du téléphone peut être vide ou illisible. */
    private fun sounds() = listOf(
        Settings.System.DEFAULT_ALARM_ALERT_URI,
        Settings.System.DEFAULT_RINGTONE_URI,
        Settings.System.DEFAULT_NOTIFICATION_URI,
    )

    private fun play(sound: Uri): MediaPlayer? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(ALARM_AUDIO)
            player.setDataSource(this, sound)
            player.isLooping = true
            // Le téléphone est peut-être contre l'oreille.
            if (audio.mode != AudioManager.MODE_NORMAL) player.setVolume(IN_CALL_VOLUME, IN_CALL_VOLUME)
            player.prepare()
            player.start()
            player
        } catch (e: IOException) {
            unplayable(player, e)
        } catch (e: RuntimeException) {
            unplayable(player, e)
        }
    }

    private fun unplayable(player: MediaPlayer, cause: Exception): MediaPlayer? {
        Log.w(TAG, "Sonnerie illisible", cause)
        player.release()
        return null
    }

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(ALARM_AUDIO)
        .build()

    private fun silence() {
        if (!sounding) return
        sounding = false
        player?.release()
        player = null
        vibrator.cancel()
        audio.abandonAudioFocusRequest(focus)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        silence()
        ringer.attach(null)
        super.onDestroy()
    }

    companion object {
        val ALARM_AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        private const val NO_ALARM = 2
        private const val IN_CALL_VOLUME = 0.125f

        /** Deux alarmes peuvent se suivre : un peu plus que leurs deux sonneries. */
        private const val MAX_WAKE = 25 * 60_000L
    }
}
