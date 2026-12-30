package com.celidur.tempomoi

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowUIModeManager
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.Repeat
import uniffi.tempomoi_ffi.Store
import uniffi.tempomoi_ffi.Theme

/** Export, import et thème, des boutons jusqu'à la vraie bibliothèque Rust. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class BackupTest {
    @get:Rule(order = 0)
    val clock = object : ExternalResource() {
        override fun before() {
            SystemClock.setCurrentTimeMillis(Instant.now().toEpochMilli())
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    @get:Rule(order = 2)
    val ui = createAndroidComposeRule<MainActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as TempoMoiApp
    private val model get() = ViewModelProvider(ui.activity)[AppViewModel::class.java]
    private val shown get() = app.getSystemService<NotificationManager>()!!.activeNotifications
    private val alarms get() = shadowOf(app.getSystemService<AlarmManager>()!!).scheduledAlarms

    private fun <T> core(block: Store.() -> T): T = runBlocking { app.storage.run(block) }

    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text), 5_000)

    private fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun at(minutes: Long) = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(minutes).toString()

    private fun advance(minutes: Long) {
        val before = app.reminders.clock
        app.reminders.clock = { before() + Duration.ofMinutes(minutes).toMillis() }
    }

    /** Touche un bouton des réglages, puis répond à la place du sélecteur du système. */
    private fun pick(button: String, file: File): Intent {
        if (ui.onAllNodes(hasText(button)).fetchSemanticsNodes().isEmpty()) {
            see("Aujourd’hui")
            ui.onNodeWithContentDescription("Réglages").performClick()
            see(button)
        }
        ui.onNodeWithText(button).performScrollTo().performClick()
        ui.waitForIdle()
        val request = shadowOf(ui.activity).nextStartedActivityForResult
        ui.runOnUiThread {
            shadowOf(ui.activity).receiveResult(
                request.intent,
                Activity.RESULT_OK,
                Intent().setData(Uri.fromFile(file)),
            )
        }
        return request.intent
    }

    private fun answer(text: String) {
        see(text)
        ui.onNodeWithText("OK").performClick()
        ui.waitUntilDoesNotExist(hasText(text), 5_000)
    }

    private fun otherPhone(fill: Store.() -> Unit): File =
        Store.open(File(folder.root, "other.db").path).use { other ->
            other.fill()
            folder.newFile("other.json").apply { writeText(other.exportBackup()) }
        }

    @Test
    fun exportsThenImportsEverything() {
        allowNotifications()
        val (list, item) = core {
            val list = createList("Courses", ListKind.SIMPLE, "green", "cart")
            val item = addItem(list.id, "Crème brûlée 🍮", "2")
            setReminder(list.id, item.id, at(60), Repeat.Weekdays(byteArrayOf(1, 5)), alarm = true)
            list.id to item.id
        }
        // Un ancien fichier plus long ne doit rien laisser derrière lui.
        val file = folder.newFile().apply { writeText("x".repeat(100_000)) }

        val request = pick("Exporter mes données", file)
        answer("Vos données sont enregistrées dans le fichier.")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.action)
        assertEquals("TempoMoi-${LocalDate.now()}.json", request.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals(content(), undated(file.readText()))

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, pick("Importer un fichier", file).action)
        answer("Tout était déjà à jour.")

        core { deleteList(list) }
        pick("Importer un fichier", file)
        answer("Ajouté ou mis à jour : 1 liste, 1 élément et 1 rappel.")
        val detail = core { list(list) }
        assertEquals("Crème brûlée 🍮" to "2", detail.items.single().let { it.text to it.quantity })
        assertTrue(core { reminder(list, item) }!!.alarm)
    }

    @Test
    fun importedPastAlertsStaySilent() {
        allowNotifications()
        val file = otherPhone {
            val list = createList("Maison", ListKind.SIMPLE, "red", "home")
            setReminder(list.id, addItem(list.id, "Arroser", null).id, at(60), Repeat.Never, alarm = true)
            setReminder(list.id, addItem(list.id, "Aspirateur", null).id, at(30), Repeat.Never)
            setReminder(list.id, addItem(list.id, "Vitres", null).id, at(60 * 30), Repeat.Never)
            setTheme(Theme.DARK)
        }
        // Une alerte de ce téléphone, échue elle aussi, doit être montrée malgré l'import.
        core {
            val mine = createList("À moi", ListKind.SIMPLE, "blue", "list")
            setReminder(mine.id, null, at(90), Repeat.Never)
        }
        advance(120)

        pick("Importer un fichier", file)
        answer("Ajouté ou mis à jour : 1 liste, 3 éléments et 3 rappels.")

        assertEquals(1, shown.size)
        assertEquals("À moi", shown.single().notification.extras.getString("android.title"))
        assertTrue(app.ringer.tags.isEmpty())
        ui.waitUntil(5_000) { model.state.value.today!!.late.size == 3 }
        assertEquals(1, alarms.size)
        assertEquals(Theme.DARK, model.state.value.theme)
        assertTrue(dark)
    }

    @Test
    fun asksForNotificationsAfterImportingReminders() {
        val file = otherPhone {
            setReminder(createList("Maison", ListKind.SIMPLE, "red", "home").id, null, at(60), Repeat.Never)
        }
        pick("Importer un fichier", file)
        answer("Ajouté ou mis à jour : 1 liste et 1 rappel.")
        ui.waitForIdle()
        val asked = shadowOf(ui.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
    }

    @Test
    fun refusesOtherFiles() {
        core { createList("Courses", ListKind.SIMPLE, "green", "cart") }
        val before = content()
        val good = otherPhone { createList("Maison", ListKind.SIMPLE, "red", "home") }.readText()
        val file = folder.newFile()

        file.writeText("{\"bonjour\":1}")
        pick("Importer un fichier", file)
        answer("Ce fichier n’est pas une sauvegarde TempoMoi.")

        file.writeText(good.replace(Regex("(\"version\"\\s*:\\s*)\\d+"), "$1999"))
        pick("Importer un fichier", file)
        answer("Mettez d’abord l’app à jour : ce fichier vient d’une version plus récente.")

        file.writeBytes(ByteArray(BackupFiles.MAX_SIZE + 1))
        pick("Importer un fichier", file)
        answer("Ce fichier dépasse 20 Mo : ce n’est pas une sauvegarde TempoMoi.")

        file.delete()
        pick("Importer un fichier", file)
        answer("Impossible de lire ou d’écrire ce fichier.")
        assertEquals(before, content())
    }

    @Test
    fun themeFollowsTheChoice() = themeChoice()

    /** Avant Android 12, l'app remplace elle-même la configuration du téléphone. */
    @Test
    @Config(sdk = [30])
    fun themeFollowsTheChoiceOnOldAndroid() = themeChoice()

    private fun themeChoice() {
        see("Aujourd’hui")
        ui.onNodeWithContentDescription("Réglages").performClick()
        see("Sombre")
        ui.onNodeWithText("Système").assertIsSelected()
        ui.onNodeWithText("Sombre").performClick()
        ui.waitUntil(5_000) { dark }
        see("Sombre")
        ui.onNodeWithText("Sombre").assertIsSelected()
        assertEquals(Theme.DARK, core { theme() })

        ui.onNodeWithText("Système").performClick()
        ui.waitUntil(5_000) { !dark }
    }

    /** L'écran est déjà sombre à sa création, avant la lecture de la base. */
    @Test
    @Config(sdk = [30])
    fun themeIsReadyBeforeTheFirstFrame() {
        ui.runOnUiThread { app.appearance.apply(Theme.DARK) }
        val next = Appearance(app).override()!!
        assertTrue(night(next))
        assertEquals(0f, next.fontScale)
    }

    /** L'export, sans sa date. */
    private fun content() = undated(core { exportBackup() })

    private fun undated(backup: String) = backup.replace(Regex("\"exported_?[aA]t\"\\s*:\\s*\"[^\"]*\""), "")

    /** Depuis Android 12, le système applique le choix lui-même : ici, on vérifie seulement la demande. */
    private val dark: Boolean
        get() = if (Appearance.followedBySystem) {
            Shadow.extract<ShadowUIModeManager>(app.getSystemService<UiModeManager>()!!).applicationNightMode ==
                UiModeManager.MODE_NIGHT_YES
        } else night(ui.activity.resources.configuration)

    private fun night(configuration: Configuration) =
        configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}
