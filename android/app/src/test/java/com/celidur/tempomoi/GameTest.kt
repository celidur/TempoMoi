package com.celidur.tempomoi

import android.os.SystemClock
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        ui.onNodeWithContentDescription("Plus").performScrollTo().performClick()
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
        ui.onNode(hasContentDescription("Prendre : Un épisode de série, 60 points")).performScrollTo().performClick()
        see("10 points")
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
        ui.onNodeWithText("Commencer").performClick()
        see("Annuler")
        ui.onNode(hasText("Commencer") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog()))
            .performClick()
        see("Encore 3 tâches avant les récompenses.")
        assertTrue(model.state.value.game!!.rewardsLocked)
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
