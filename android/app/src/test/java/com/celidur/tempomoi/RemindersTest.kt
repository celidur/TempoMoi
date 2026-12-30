package com.celidur.tempomoi

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.SystemClock
import android.os.Vibrator
import android.provider.Settings
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModelProvider
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.Repeat
import uniffi.tempomoi_ffi.Store

/** Du cœur Rust à la notification, avec les alarmes et les diffusions simulées par Robolectric. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class RemindersTest {
    private val players = mutableListOf<MediaPlayer>()

    /** Robolectric démarre en 1970, alors que l'app lit l'heure réelle. */
    @get:Rule(order = 0)
    val clock = object : ExternalResource() {
        override fun before() {
            SystemClock.setCurrentTimeMillis(Instant.now().toEpochMilli())
            ShadowAlarmManager.setAutoSchedule(true)
            ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(3_000, 0) }
            ShadowMediaPlayer.setCreateListener { player, _ -> players += player }
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @get:Rule(order = 1)
    val ui = createAndroidComposeRule<MainActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as TempoMoiApp
    private val alarms get() = shadowOf(app.getSystemService<AlarmManager>()!!).scheduledAlarms
    private val shown: List<Notification>
        get() = app.getSystemService<NotificationManager>()!!.activeNotifications.map { it.notification }

    private fun <T> core(block: Store.() -> T): T = runBlocking { app.storage.run(block) }

    private fun refresh() = core { app.reminders.refresh(this) }

    private fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun await(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            ui.waitForIdle()
            assertTrue("Attente dépassée : $what", System.nanoTime() < end)
            Thread.sleep(10)
        }
    }

    /** Avance l'heure de l'app, puis celle de Robolectric, qui déclenche les alarmes échues. */
    private fun advance(minutes: Long) {
        val before = app.reminders.clock
        app.reminders.clock = { before() + Duration.ofMinutes(minutes).toMillis() }
        ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes))
    }

    private fun inMinutes(minutes: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(System.currentTimeMillis()), ZoneId.systemDefault())
            .truncatedTo(ChronoUnit.MINUTES).plusMinutes(minutes)

    private fun millis(at: LocalDateTime) = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Une liste « Courses » avec « Lait », et son rappel. */
    private fun milk(at: LocalDateTime, repeat: Repeat = Repeat.Never, alarm: Boolean = false): Pair<String, String> {
        // L'app programme aussi ses alarmes au démarrage : en retard, elle pourrait les reposer après `shutDown`.
        val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
        await("démarrage") { model.state.value.lists != null }
        ui.waitForIdle()
        val ids = core {
            val list = createList("Courses", ListKind.SIMPLE, "green", "cart")
            val item = addItem(list.id, "Lait", null)
            setReminder(list.id, item.id, at.toString(), repeat, alarm)
            list.id to item.id
        }
        refresh()
        return ids
    }

    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)

    private fun Notification.text() = extras.getString(Notification.EXTRA_TEXT)

    private fun Notification.press(label: String) = actions.single { it.title == label }.actionIntent.send()

    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text), 5_000)

    private fun openCourses() {
        ui.runOnUiThread { ViewModelProvider(ui.activity)[AppViewModel::class.java].reload() }
        ui.onNode(hasText("Listes") and isSelectable()).performClick()
        see("Courses")
        ui.onNodeWithText("Courses").performClick()
        ui.waitUntilAtLeastOneExists(hasSetTextAction(), 5_000)
    }

    @Test
    fun keepsExactlyTheNextSixtyAlarms() {
        val at = inMinutes(10)
        val (listId, itemId) = milk(at, Repeat.Days(1u))
        assertEquals((0L until 60).map { millis(at.plusDays(it)) }, alarms.map { it.triggerAtMs }.sorted())
        assertTrue(alarms.all { it.isAllowWhileIdle && it.windowLengthMs == 0L })

        // Le nouveau rappel remplace toutes les anciennes alarmes.
        core { setReminder(listId, itemId, at.plusHours(1).toString(), Repeat.Never) }
        refresh()
        assertEquals(listOf(millis(at.plusHours(1))), alarms.map { it.triggerAtMs })

        core { setChecked(itemId, true) }
        refresh()
        assertEquals(0, alarms.size)
    }

    @Test
    fun ringsThenCompletes() {
        allowNotifications()
        val (listId, _) = milk(inMinutes(10))
        advance(9)
        assertEquals(0, shown.size)
        advance(2)
        await("notification") { shown.size == 1 }
        assertEquals("Lait" to "Courses", shown.single().title() to shown.single().text())

        shown.single().press("Fait")
        await("retrait") { shown.isEmpty() }
        assertTrue(core { list(listId) }.items.single().checked)
    }

    @Test
    fun snoozesForThirtyMinutes() {
        allowNotifications()
        milk(inMinutes(10))
        advance(11)
        await("notification") { shown.size == 1 }
        val pressed = app.reminders.clock()
        shown.single().press("Plus tard")
        await("report") { shown.isEmpty() && alarms.size == 1 }
        assertTrue(alarms.single().triggerAtMs - pressed in 1_800_000L..1_810_000L)

        advance(31)
        await("seconde notification") { shown.size == 1 }
        // Une alerte montrée n'est pas montrée de nouveau.
        app.getSystemService<NotificationManager>()!!.cancelAll()
        refresh()
        assertEquals(0, shown.size)
    }

    private val Notification.insistent get() = flags and Notification.FLAG_INSISTENT != 0

    /** Robolectric note les services demandés sans les lancer. */
    private fun runService(): ServiceController<AlarmService> {
        assertEquals(AlarmService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        return Robolectric.buildService(AlarmService::class.java).create().startCommand(0, 1).also { service = it }
    }

    private lateinit var service: ServiceController<AlarmService>
    private val vibrating get() = shadowOf(app.getSystemService<Vibrator>()!!).isVibrating
    private val serviceStopped get() = shadowOf(service.get()).isStoppedBySelf

    /** Lance la sonnerie de « Lait » : `advance` a déclenché l'alarme. */
    private fun awaitRinging(count: Int = 1) {
        await("service demandé") { app.ringer.tags.size == count }
        runService()
        ui.waitForIdle()
        assertEquals(count, shown.size)
        assertTrue(vibrating)
    }

    /** Fait sonner l'alarme de « Lait », et renvoie sa liste et son élément. */
    private fun ring(repeat: Repeat = Repeat.Never): Pair<String, String> {
        allowNotifications()
        val ids = milk(inMinutes(10), repeat, alarm = true)
        advance(11)
        awaitRinging()
        return ids
    }

    @Test
    fun anAlarmRingsUntilStoppedWithoutCheckingAnything() {
        val (listId, _) = ring()
        val alarm = shown.single()
        assertEquals(Reminders.ALARM_CHANNEL, alarm.channelId)
        assertNotNull(alarm.deleteIntent)
        assertEquals(Notification.CATEGORY_ALARM, alarm.category)
        assertEquals(listOf("Fait", "Plus tard", "Arrêter"), alarm.actions.map { it.title })
        // Le service sonne, donc le canal se tait.
        val manager = app.getSystemService<NotificationManager>()!!
        assertNull(manager.getNotificationChannel(Reminders.ALARM_CHANNEL).sound)
        val player = players.last()
        assertTrue(player.isPlaying && player.isLooping)
        assertEquals(AudioAttributes.USAGE_ALARM, shadowOf(player).audioAttributes.usage)

        alarm.press("Arrêter")
        await("arrêt") { shown.isEmpty() && serviceStopped }
        assertFalse(vibrating)
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(player).state)
        assertFalse(core { list(listId) }.items.single().checked)
        assertEquals(1, core { app.reminders.today(this) }.late.size)
        refresh()
        assertEquals(0, shown.size)
    }

    @Test
    fun aSnoozedAlarmRingsAgain() {
        ring()
        shown.single().press("Plus tard")
        await("report") { shown.isEmpty() && alarms.size == 1 }
        assertNotNull(alarms.single().alarmClockInfo)
        advance(31)
        service.destroy()
        awaitRinging()
    }

    @Test
    fun anUnansweredAlarmLeavesASilentNotification() {
        ring()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(10))
        await("fin de la sonnerie") { serviceStopped }
        assertFalse(vibrating)
        val missed = shown.single()
        assertEquals(Reminders.CHANNEL, missed.channelId)
        assertEquals(listOf("Fait", "Plus tard"), missed.actions.map { it.title })
        assertEquals(NotificationCompat.GROUP_ALERT_SUMMARY, missed.groupAlertBehavior)
    }

    @Test
    fun answeringOneOfTwoAlarmsKeepsTheOtherRinging() {
        allowNotifications()
        val at = inMinutes(10)
        val (listId, _) = milk(at, alarm = true)
        core { setReminder(listId, addItem(listId, "Pain", null).id, at.toString(), Repeat.Never, true) }
        refresh()
        advance(11)
        awaitRinging(2)
        assertEquals(1, players.count { it.isPlaying })

        // La première alarme est celle que porte le service.
        val carried = shadowOf(service.get()).lastForegroundNotification.title()
        shown.single { it.title() == carried }.press("Arrêter")
        // La notification disparaît d'abord, puis le service prend l'autre alarme sur le fil d'affichage.
        await("première réponse") {
            shown.size == 1 && shown.single().title() == shadowOf(service.get()).lastForegroundNotification.title()
        }
        assertTrue(vibrating && !serviceStopped)
        assertEquals(1, players.count { it.isPlaying })

        shown.single().press("Arrêter")
        await("seconde réponse") { shown.isEmpty() && serviceStopped }
        assertFalse(vibrating)
    }

    @Test
    fun aRefusedServiceFallsBackToAnInsistentNotification() {
        allowNotifications()
        val (_, _) = milk(inMinutes(10), alarm = true)
        advance(11)
        await("service demandé") { app.ringer.tags.size == 1 }
        app.ringer.fallBack(IllegalStateException("refus"))
        val alarm = shown.single()
        assertTrue(alarm.insistent)
        assertEquals(Reminders.FALLBACK_CHANNEL, alarm.channelId)
        assertTrue(alarm.timeoutAfter in 480_000L..600_000L)
        val channel = app.getSystemService<NotificationManager>()!!.getNotificationChannel(Reminders.FALLBACK_CHANNEL)
        assertEquals(AudioAttributes.USAGE_ALARM, channel.audioAttributes.usage)
        assertEquals(Settings.System.DEFAULT_ALARM_ALERT_URI, channel.sound)
        alarm.press("Arrêter")
        await("arrêt") { shown.isEmpty() }
    }

    /** Android ferme l'app si un service demandé ne montre jamais sa notification. */
    @Test
    fun anAlarmAnsweredBeforeTheServiceStartsClosesItCleanly() {
        allowNotifications()
        milk(inMinutes(10), alarm = true)
        advance(11)
        await("service demandé") { app.ringer.tags.size == 1 }
        app.ringer.tags.forEach(app.ringer::stop)
        runService()
        // Robolectric oublie la notification retirée, mais garde son numéro.
        assertTrue(shadowOf(service.get()).lastForegroundNotificationId != 0)
        assertTrue(serviceStopped)
        assertFalse(vibrating)
        assertEquals(0, shown.size)
    }

    @Test
    fun openingTheAlarmStopsIt() {
        ring()
        val open = shadowOf(shown.single().contentIntent).savedIntent
        ui.runOnUiThread { ReflectionHelpers.callInstanceMethod<Any>(ui.activity, "onNewIntent", ReflectionHelpers.ClassParameter.from(Intent::class.java, open)) }
        await("arrêt") { shown.isEmpty() && serviceStopped }
    }

    @Test
    fun checkingRemovingOrChangingTheReminderSilencesTheAlarm() {
        val (listId, itemId) = ring()
        val target = ReminderTarget(listId, itemId, "Lait")
        val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
        ui.runOnUiThread { model.setChecked(itemId, true) }
        await("silence après avoir coché") { shown.isEmpty() }

        fun again() {
            core {
                setChecked(itemId, false)
                setReminder(listId, itemId, inAppMinutes(5).toString(), Repeat.Never, true)
            }
            refresh()
            service.destroy()
            advance(6)
            awaitRinging()
        }
        again()
        ui.runOnUiThread { model.setReminder(target, inAppMinutes(90), Repeat.Never, alarm = true) }
        await("silence après un changement") { shown.isEmpty() }

        again()
        ui.runOnUiThread { model.removeReminder(core { reminder(listId, itemId) }!!.id) }
        await("silence après une suppression") { shown.isEmpty() }

        again()
        ui.runOnUiThread { model.deleteList(listId) }
        await("silence après la suppression de la liste") { shown.isEmpty() }
    }

    private fun inAppMinutes(minutes: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(app.reminders.clock()), ZoneId.systemDefault())
            .truncatedTo(ChronoUnit.MINUTES).plusMinutes(minutes)

    @Test
    fun anotherChangeDoesNotSilenceTheAlarm() {
        val (listId, _) = ring()
        core { addItem(listId, "Pain", null) }
        refresh()
        ui.waitForIdle()
        assertEquals(1, shown.size)
        assertTrue(vibrating)
    }

    @Test
    fun anAlarmMissedForMoreThanTenMinutesIsANotification() {
        allowNotifications()
        milk(inMinutes(10), alarm = true)
        shutDown()
        advance(25)
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        await("rattrapage") { shown.size == 1 }
        assertFalse(shown.single().insistent)
        assertEquals(Reminders.CHANNEL, shown.single().channelId)
        assertEquals(0L, shown.single().timeoutAfter)
    }

    @Test
    fun switchingToAnAlarmAtTheSameHourReschedules() {
        val at = inMinutes(10)
        val (listId, itemId) = milk(at)
        assertNull(alarms.single().alarmClockInfo)
        core { setReminder(listId, itemId, at.toString(), Repeat.Never, true) }
        refresh()
        assertEquals(millis(at), alarms.single().alarmClockInfo!!.triggerTime)
        core { setReminder(listId, itemId, at.toString(), Repeat.Never, false) }
        refresh()
        assertNull(alarms.single().alarmClockInfo)
    }

    @Test
    fun withoutPermissionAnAlarmIsANotification() {
        allowNotifications()
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        milk(inMinutes(10), alarm = true)
        assertNull(alarms.single().alarmClockInfo)
        advance(11)
        // Une alarme approximative peut attendre : l'ouverture de l'app la rattrape.
        refresh()
        assertFalse(shown.single().insistent)
        assertEquals(Reminders.CHANNEL, shown.single().channelId)
    }

    @Test
    fun turnsOnTheAlarmFromTheSheet() {
        allowNotifications()
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        app.reminders.exactAsked = true
        core { createList("Courses", ListKind.SIMPLE, "green", "cart") }
        openCourses()
        ui.onNodeWithContentDescription("Options").performClick()
        ui.onNodeWithText("Rappel").performClick()
        see("Sonne même en silencieux.")
        ui.onNode(isToggleable() and hasText("Alarme")).performScrollTo().assertIsOff().performClick().assertIsOn()
        see("Sans autorisation, cette alarme sera une simple notification.")
        ui.onNodeWithText("Enregistrer").performScrollTo().performClick()
        see("Autoriser les alarmes ?")
        ui.onNodeWithText("Non merci").performClick()
        ui.waitUntilAtLeastOneExists(hasContentDescription("Alarme"), 5_000)
        assertTrue(core { reminder(lists().single().id, null) }!!.alarm)
    }

    @Test
    fun aRepeatedReminderContinuesAfterDone() {
        allowNotifications()
        val at = inMinutes(10)
        val (listId, _) = milk(at, Repeat.Days(1u))
        advance(11)
        await("notification") { shown.size == 1 }
        shown.single().press("Fait")
        await("retrait") { shown.isEmpty() }
        assertEquals(false, core { list(listId) }.items.single().checked)
        await("prolongation") { alarms.size == 60 }
        assertEquals(millis(at.plusDays(60)), alarms.maxOf { it.triggerAtMs })
    }

    @Test
    fun aListReminderSaysItIsTimeAndOpensTheList() {
        allowNotifications()
        core {
            val list = createList("Valise", ListKind.TEMPLATE, "blue", "suitcase")
            setReminder(list.id, null, inMinutes(5).toString(), Repeat.Never)
        }
        refresh()
        advance(6)
        await("notification") { shown.size == 1 }
        assertEquals("Valise" to "C’est l’heure", shown.single().title() to shown.single().text())

        val open = shadowOf(shown.single().contentIntent).savedIntent
        ui.runOnUiThread { ReflectionHelpers.callInstanceMethod<Any>(ui.activity, "onNewIntent", ReflectionHelpers.ClassParameter.from(Intent::class.java, open)) }
        see("Rien à faire ici")
    }

    /** Un redémarrage vide les alarmes et la mémoire du processus, mais pas les fichiers. */
    private fun shutDown() {
        val manager = app.getSystemService<AlarmManager>()!!
        for (slot in 0 until Reminders.ALARM_LIMIT) PendingIntent.getBroadcast(
            app,
            slot,
            Intent(app, AlertReceiver::class.java).setAction(AlertReceiver.ALARM),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )?.let(manager::cancel)
        ReflectionHelpers.setField(app.reminders, "scheduled", null)
        assertEquals(0, alarms.size)
    }

    @Test
    fun reschedulesAfterEverySystemEvent() {
        milk(inMinutes(10))
        for (event in listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )) {
            shutDown()
            app.sendBroadcast(Intent(event))
            await(event) { alarms.size == 1 }
        }
    }

    @Test
    fun showsWhatWasMissedWhileThePhoneWasOff() {
        allowNotifications()
        milk(inMinutes(10), Repeat.Days(1u))
        shutDown()
        advance(3 * 24 * 60)
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        await("notification") { shown.size == 1 }
        await("alarmes") { alarms.size == 60 }
    }

    @Test
    fun fallsBackToApproximateAlarms() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        milk(inMinutes(10))
        assertTrue(alarms.single().windowLengthMs != 0L)

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        refresh()
        assertEquals(0L, alarms.single().windowLengthMs)
    }

    @Test
    fun setsThenRemovesAReminderFromTheItem() {
        allowNotifications()
        val (listId, itemId) = core {
            val list = createList("Courses", ListKind.SIMPLE, "green", "cart")
            list.id to addItem(list.id, "Lait", null).id
        }
        openCourses()
        see("Lait")
        ui.onNodeWithText("Lait").performTouchInput { longClick() }
        see("Ajouter un rappel")
        ui.onNodeWithText("Ajouter un rappel").performScrollTo().performClick()
        see("Jours de la semaine")
        ui.onNodeWithText("Jours de la semaine").performScrollTo().performClick()
        for (day in listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")) {
            if (day != LocalDateTime.now().plusHours(1).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.FRENCH)) {
                ui.onNodeWithContentDescription(day).performScrollTo().performClick()
            }
        }
        ui.onAllNodes(hasText("Enregistrer")).let { it[1] }.performScrollTo().performClick()
        await("rappel") { core { reminder(listId, itemId) } != null }
        val saved = core { reminder(listId, itemId) }!!
        assertTrue((saved.repeat as Repeat.Weekdays).days.size >= 6)
        ui.waitUntilAtLeastOneExists(hasContentDescription("Rappel"), 5_000)
        assertEquals(60, alarms.size)
        assertNull(ViewModelProvider(ui.activity)[AppViewModel::class.java].state.value.message)
    }

    @Test
    fun refusesAPastTimeAndEditsAnExistingReminder() {
        val (listId, itemId) = core {
            val list = createList("Courses", ListKind.SIMPLE, "green", "cart")
            val item = addItem(list.id, "Lait", null)
            setReminder(list.id, item.id, "2020-01-01T08:00", Repeat.Never)
            list.id to item.id
        }
        openCourses()
        ui.onNodeWithText("Lait").performTouchInput { longClick() }
        see("Ajouter un rappel")
        ui.onNodeWithText("Ajouter un rappel").performScrollTo().performClick()
        see("Jamais")
        ui.onAllNodes(hasText("Enregistrer"))[1].performScrollTo().performClick()
        see("Cette heure est déjà passée.")

        ui.onNodeWithText("Tous les N jours").performScrollTo().performClick()
        ui.onNode(hasSetTextAction() and hasText("Nombre de jours", substring = true)).performTextReplacement("3")
        ui.onAllNodes(hasText("Enregistrer"))[1].performScrollTo().performClick()
        await("répétition") { (core { reminder(listId, itemId) }?.repeat as? Repeat.Days)?.every == 3u }
    }

    @Test
    fun removesAListReminderFromTheMenu() {
        val listId = core {
            val list = createList("Courses", ListKind.SIMPLE, "green", "cart")
            setReminder(list.id, null, inMinutes(90).toString(), Repeat.Weekdays(byteArrayOf(1, 5)))
            list.id
        }
        refresh()
        assertArrayEquals(byteArrayOf(1, 5), (core { reminder(listId, null) }!!.repeat as Repeat.Weekdays).days)
        openCourses()
        ui.waitUntilAtLeastOneExists(hasContentDescription("Rappel"), 5_000)
        ui.onNodeWithContentDescription("Options").performClick()
        ui.onNodeWithText("Rappel").performClick()
        see("Supprimer le rappel")
        ui.onNodeWithText("Supprimer le rappel").performScrollTo().performClick()
        await("suppression") { core { reminder(listId, null) } == null && alarms.isEmpty() }
        ui.waitUntilDoesNotExist(hasContentDescription("Rappel"), 5_000)
    }

    @Test
    fun asksForNotificationsOnlyWhenAReminderIsSaved() {
        assertNull(shadowOf(ui.activity).lastRequestedPermission)
        saveListReminder()
        await("demande") { shadowOf(ui.activity).lastRequestedPermission != null }
        val request = shadowOf(ui.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), request.requestedPermissions.toList())

        // Refus : le rappel reste, et le message mène aux réglages.
        app.getSystemService<NotificationManager>()!!.let { shadowOf(it).setNotificationsEnabled(false) }
        ui.runOnUiThread {
            ui.activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(-1))
        }
        see("Rappel enregistré, mais les notifications sont bloquées.")
        assertEquals(1, alarms.size)
        ui.onNodeWithText("Réglages").performClick()
        await("réglages") {
            shadowOf(ui.activity).nextStartedActivity?.action == android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
        }
    }

    @Test
    fun offersExactAlarmsOnce() {
        allowNotifications()
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        saveListReminder()
        see("Sonner à l’heure pile ?")
        ui.onNodeWithText("Réglages").performClick()
        val started = shadowOf(ui.activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, started.action)
        assertTrue(app.reminders.exactAsked)
    }

    private fun saveListReminder() {
        core { createList("Courses", ListKind.SIMPLE, "green", "cart") }
        openCourses()
        ui.onNodeWithContentDescription("Options").performClick()
        ui.onNodeWithText("Rappel").performClick()
        see("Jamais")
        ui.onNodeWithText("Enregistrer").performScrollTo().performClick()
    }
}
