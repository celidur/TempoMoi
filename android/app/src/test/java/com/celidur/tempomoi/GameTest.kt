package com.celidur.tempomoi

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.Store

/** Mode jeu, avec la vraie bibliothèque Rust. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class GameTest {
    @get:Rule(order = 0)
    val clock = object : ExternalResource() {
        override fun before() {
            SystemClock.setCurrentTimeMillis(Instant.now().toEpochMilli())
        }
    }

    @get:Rule(order = 1)
    val ui = createAndroidComposeRule<MainActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as TempoMoiApp
    private val model get() = ViewModelProvider(ui.activity)[AppViewModel::class.java]

    private fun <T> core(block: Store.() -> T): T = runBlocking { app.storage.run(block) }

    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text), 5_000)

    private fun gone(text: String) = ui.waitUntilDoesNotExist(hasText(text), 5_000)

    /** L'écran du jeu ne compose que ce qui est visible. */
    private fun reveal(matcher: SemanticsMatcher) {
        // L'écran peut encore être en train de s'ouvrir.
        ui.waitUntilExactlyOneExists(hasScrollToNodeAction(), 5_000)
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
    }

    private fun reload() = ui.runOnUiThread { model.reload() }

    private fun routine(count: Int) = core {
        val list = createList("Matin", ListKind.ROUTINE, "orange", "sun").id
        list to List(count) { addItem(list, "Tâche $it", null).id }
    }

    private fun play() = core {
        setGameSettings(gameSettings().copy(enabled = true), app.reminders.zone, app.reminders.clock())
    }

    @Test
    fun theGameStaysHiddenUntilTurnedOnInSettings() {
        routine(3)
        reload()
        see("Matin")
        gone("Jeu")
        ui.onNodeWithContentDescription("Réglages").performClick()
        see("Mode jeu")
        ui.onNode(hasText("Mode jeu") and isToggleable()).performScrollTo().performClick()
        see("Boss du jour")
        ui.waitUntil(5_000) { core { gameSettings().enabled } }
        ui.onNode(hasText("Boss du jour") and isToggleable()).performScrollTo().performClick()
        ui.waitUntil(5_000) { !core { gameSettings().boss } }
        ui.onNodeWithContentDescription("Plus : Tâches par jour").performScrollTo().performClick()
        ui.waitUntil(5_000) { core { gameSettings().goal } == 4u }
    }

    @Test
    fun tasksBeatTheBossThenPayForAReward() {
        routine(3)
        play()
        reload()
        see("Encore 3 tâches pour le battre.")
        ui.onNodeWithText("Matin").performClick()
        repeat(3) {
            see("Tâche $it")
            ui.onNodeWithText("Tâche $it").performClick()
        }
        see("Battu ! Vos points sont à l’abri.")
        ui.onNodeWithContentDescription("Retour").performClick()
        ui.waitUntilAtLeastOneExists(hasText("Jeu") and isSelectable(), 5_000)
        ui.onNode(hasText("Jeu") and isSelectable()).performClick()
        see("70 points")
        val series = hasContentDescription("Prendre : Un épisode de série, 60 points")
        reveal(series)
        ui.onNode(series).performClick()
        reveal(hasText("10 points"))
        see("Récompense méritée, profitez-en !")
        ui.onNodeWithText("Annuler").performClick()
        see("70 points")
    }

    @Test
    fun aStudyDayRaisesTheGoalAndLocksRewards() {
        val (_, items) = routine(5)
        play()
        core { items.take(2).forEach { setChecked(it, true) } }
        reload()
        ui.runOnUiThread { model.show(Tab.GAME) }
        see("20 points")
        reveal(hasText("Commencer"))
        ui.onNodeWithText("Commencer").performClick()
        see("Annuler")
        ui.onNode(hasText("Commencer") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog()))
            .performClick()
        see("Encore 3 tâches avant les récompenses.")
        assertTrue(model.state.value.game!!.rewardsLocked)
    }

    /** Assez de points pour jouer avec la carte et le compagnon. */
    private fun earn(tasks: Int) {
        val (_, items) = routine(tasks)
        play()
        core { items.forEach { setChecked(it, true) } }
        reload()
        ui.runOnUiThread { model.show(Tab.GAME) }
    }

    private fun tap(text: String) {
        reveal(hasText(text) and hasClickAction())
        ui.onNode(hasText(text) and hasClickAction()).performClick()
    }

    @Test
    fun pointsMoveTheCompanionOnTheMap() {
        earn(20)
        see("240 points")
        see("Prairie des Débuts")
        tap("Avancer, 200 points")
        see("40 points")
        see("Étape 2 sur 5")
        ui.onNodeWithText("Annuler").performClick()
        see("240 points")
        see("Étape 1 sur 5")
    }

    @Test
    fun theCompanionIsNamedAndDressed() {
        earn(20)
        see("Compagnon")
        ui.onNodeWithText("240 points").performClick()
        see("Équipement")
        ui.onNodeWithContentDescription("Prendre : Lunettes, 100 points").performScrollTo().performClick()
        ui.waitUntilAtLeastOneExists(hasText("Lunettes") and isToggleable(), 5_000)
        ui.onNode(hasSetTextAction()).performScrollTo().performTextInput("Pixel")
        ui.onNodeWithContentDescription("Vert").performScrollTo().performClick()
        ui.onNodeWithText("Enregistrer").performScrollTo().performClick()
        see("Pixel")
        see("140 points")
        val companion = core { app.reminders.game(this)!!.companion!! }
        assertEquals("green", companion.color)
        assertEquals(listOf("glasses"), companion.gear.filter { it.worn }.map { it.id })
    }

    @Test
    fun aFocusSessionEndsWithPointsAndANotification() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        earn(1)
        tap("Démarrer")
        see("Les points arrivent à la fin.")
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
        assertEquals(1, alarms.size)
        val before = app.reminders.clock
        app.reminders.clock = { before() + 25 * 60_000 }
        alarms.single().operation!!.send()
        see("20 points")
        see("1 séance terminée aujourd’hui.")
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertTrue(shown.any { it.extras.getString("android.title") == "Séance terminée" })
    }

    @Test
    fun everyPartCanBeTurnedOff() {
        earn(1)
        see("Prairie des Débuts")
        core {
            val off = gameSettings().copy(boss = false, map = false, focus = false, companion = false, study = false)
            setGameSettings(off, app.reminders.zone, app.reminders.clock())
        }
        reload()
        listOf("Prairie des Débuts", "Séance de concentration", "Compagnon", "Grosse journée d’étude").forEach(::gone)
        see("10 points")
    }

    @Test
    fun aBiteIsShownUntilUnderstood() {
        val (_, items) = routine(3)
        play()
        core { items.forEach { setChecked(it, true) } }
        val before = app.reminders.clock
        // Le premier jour ne coûte rien, le deuxième si.
        app.reminders.clock = { before() + Duration.ofDays(2).toMillis() }
        reload()
        see("Le boss vous a mangé 45 points.")
        ui.onNodeWithText("Compris").performClick()
        gone("Le boss vous a mangé 45 points.")
        ui.waitUntil(5_000) { core { game(app.reminders.zone, app.reminders.clock()) }.bite == null }
        assertEquals(25u, core { game(app.reminders.zone, app.reminders.clock()) }.points)
    }
}
