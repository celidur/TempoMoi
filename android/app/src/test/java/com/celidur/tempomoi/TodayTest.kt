package com.celidur.tempomoi

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModelProvider
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.Repeat
import uniffi.tempomoi_ffi.Store

/** Accueil, modèles et routines, avec la vraie bibliothèque Rust. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class TodayTest {
    @get:Rule(order = 0)
    val clock = object : ExternalResource() {
        override fun before() {
            SystemClock.setCurrentTimeMillis(Instant.now().toEpochMilli())
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @get:Rule(order = 1)
    val ui = createAndroidComposeRule<MainActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as TempoMoiApp
    private val model get() = ViewModelProvider(ui.activity)[AppViewModel::class.java]
    private val alarms get() = shadowOf(app.getSystemService<AlarmManager>()!!).scheduledAlarms
    private val shown get() = app.getSystemService<NotificationManager>()!!.activeNotifications

    private fun <T> core(block: Store.() -> T): T = runBlocking { app.storage.run(block) }

    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text), 5_000)

    private fun gone(text: String) = ui.waitUntilDoesNotExist(hasText(text), 5_000)

    private fun reload() = ui.runOnUiThread { model.reload() }

    private fun advance(hours: Long) {
        val before = app.reminders.clock
        app.reminders.clock = { before() + Duration.ofHours(hours).toMillis() }
    }

    private val now: LocalDateTime = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)

    private fun Store.startDayAt(time: LocalDateTime) = setDayStart((time.hour * 60 + time.minute).toUInt())

    private fun Store.remind(listId: String, itemId: String?, at: LocalDateTime, repeat: Repeat = Repeat.Never) =
        setReminder(listId, itemId, at.toString(), repeat)

    private fun routine() = core {
        val list = createList("Matin", ListKind.ROUTINE, "orange", "sun")
        list.id to addItem(list.id, "Vitamines", null).id
    }

    @Test
    fun anEmptyDayLeadsToTheLists() {
        see("Rien de prévu aujourd’hui")
        ui.onNodeWithText("Voir mes listes").performClick()
        see("Aucune liste")
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        see("Rien de prévu aujourd’hui")
    }

    @Test
    fun showsLateRoutinesAndUpcoming() {
        core {
            startDayAt(now.minusHours(1))
            val home = createList("Maison", ListKind.SIMPLE, "red", "home").id
            remind(home, addItem(home, "Plantes", null).id, now.plusHours(1))
            remind(home, addItem(home, "Poubelles", null).id, now.plusHours(4))
        }
        val (_, item) = routine()
        advance(2)
        reload()
        listOf("En retard", "Plantes", "Routines", "0 sur 1", "Plus tard aujourd’hui", "Poubelles").forEach(::see)

        ui.onNodeWithText("Fait").performClick()
        gone("Plantes")
        assertEquals(1, core { list(lists().first { it.name == "Maison" }.id) }.items.count { it.checked })

        ui.onNodeWithText("Matin").performClick()
        see("Vitamines")
        ui.onNodeWithText("Vitamines").performClick()
        ui.onNodeWithContentDescription("Retour").performClick()
        ui.waitUntil(5_000) { model.state.value.today!!.routines.single().done == 1u }
        assertTrue(core { list(lists().first { it.name == "Matin" }.id) }.items.single { it.id == item }.checked)
    }

    @Test
    fun snoozesALateReminderFromToday() {
        core {
            startDayAt(now.minusHours(1))
            val home = createList("Maison", ListKind.SIMPLE, "red", "home").id
            remind(home, addItem(home, "Plantes", null).id, now.plusHours(1))
        }
        advance(2)
        reload()
        see("En retard")
        ui.onNodeWithText("Plus tard").performClick()
        gone("En retard")
        see("Plus tard aujourd’hui")
        ui.waitUntil(5_000) { alarms.size == 1 }
        val delay = alarms.single().triggerAtMs - app.reminders.clock()
        assertTrue(delay in 1_780_000L..1_800_000L)
    }

    @Test
    fun anOpenAppResetsRoutinesWhenTheDayStarts() {
        val (list, item) = routine()
        core {
            startDayAt(now.plusHours(2))
            setChecked(item, true)
        }
        reload()
        ui.waitUntil(5_000) { model.state.value.today?.routines?.singleOrNull()?.done == 1u }
        advance(3)
        // L'app vérifie l'heure chaque minute.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        ui.waitUntil(5_000) { model.state.value.today!!.routines.single().done == 0u }
        assertFalse(core { list(list) }.items.single().checked)
    }

    /** Fait avant l'heure du rappel, puis remis à zéro : rien ne doit sonner pour la veille. */
    @Test
    fun aSystemEventResetsRoutinesWithoutAFalseAlert() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val (list, item) = routine()
        core {
            startDayAt(now.plusHours(2))
            remind(list, item, now.plusHours(1), Repeat.Days(1u))
            setChecked(item, true)
            app.reminders.refresh(this)
        }
        advance(3)
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        ui.waitForIdle()
        ui.waitUntil(5_000) { !core { list(list) }.items.single().checked }
        ui.waitUntil(5_000) { alarms.size == 60 }
        assertEquals(0, shown.size)
        val first = Instant.ofEpochMilli(alarms.minOf { it.triggerAtMs }).atZone(ZoneId.systemDefault()).toLocalDateTime()
        assertEquals(now.plusHours(1).plusDays(1), first)
    }

    @Test
    fun aNewReminderDoesNotRingForAnHourAlreadyPassed() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val (list, item) = routine()
        core { app.reminders.refresh(this) }
        advance(2)
        ui.runOnUiThread {
            model.setReminder(ReminderTarget(list, item, "Vitamines"), now.plusHours(1), Repeat.Days(1u))
        }
        ui.waitUntil(5_000) { alarms.size == 60 }
        assertEquals(0, shown.size)
    }

    @Test
    fun usesATemplateUnderANewName() {
        val template = core {
            val list = createList("Valise", ListKind.TEMPLATE, "blue", "suitcase")
            addItem(list.id, "Passeport", null)
            addItem(list.id, "Chargeur", "2")
            list.id
        }
        reload()
        ui.runOnUiThread { model.open(template) }
        see("Passeport")
        see("2 éléments")
        ui.onNode(isToggleable()).assertDoesNotExist()
        ui.onNodeWithText("Utiliser ce modèle").performClick()
        see("Créer la liste")
        ui.onNode(hasSetTextAction() and hasText("Valise")).performTextReplacement("Rome")
        ui.onNodeWithText("Créer la liste").performClick()
        see("Rome")
        see("0 sur 2")
        val copy = core { lists() }.single { it.name == "Rome" }
        assertEquals(ListKind.SIMPLE, copy.kind)

        // Toucher un élément du modèle le modifie.
        ui.runOnUiThread { model.open(template) }
        see("Utiliser ce modèle")
        ui.onNodeWithText("Passeport").performClick()
        see("Modifier l’élément")
    }

    @Test
    fun changesTheStartOfTheDay() {
        see("Rien de prévu aujourd’hui")
        ui.onNodeWithContentDescription("Réglages").performClick()
        see("Les routines se remettent à zéro à cette heure.")
        see("04:00")
        ui.runOnUiThread { model.setDayStart(6 * 60 + 30) }
        see("06:30")
        assertEquals(390u, core { dayStart() })
    }
}
