package com.celidur.tempomoi

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.Repeat

/** Dessine les écrans dans app/build/screenshots, pour les relire à l'œil. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class ScreenshotTest {
    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    @Test
    @Config(qualifiers = "fr-w393dp-h852dp-xxhdpi")
    fun light() = screens("light")

    @Test
    @Config(qualifiers = "fr-w393dp-h852dp-night-xxhdpi")
    fun dark() = screens("dark")

    @Test
    @Config(qualifiers = "fr-w393dp-h852dp-xxhdpi", fontScale = 2f)
    fun largeText() = screens("large")

    private val problems = mutableSetOf<String>()

    private fun screens(name: String) {
        visit(name)
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun visit(name: String) {
        save("empty-today-$name", "Rien de prévu aujourd’hui")
        ui.onNode(hasText("Listes") and isSelectable()).performClick()
        save("empty-$name", "Aucune liste")
        runBlocking {
            (ui.activity.application as TempoMoiApp).storage.run {
                val shopping = createList("Courses", ListKind.SIMPLE, "green", "cart")
                addItem(shopping.id, "Tomates", "1 kg")
                val bread = addItem(shopping.id, "Pain", null)
                updateItem(bread.id, "Pain", null, "Complet, tranché si possible")
                val tomorrow = LocalDate.now().plusDays(1)
                setReminder(shopping.id, null, tomorrow.atTime(18, 0).toString(), Repeat.Never, alarm = true)
                setReminder(shopping.id, bread.id, tomorrow.atTime(7, 30).toString(), Repeat.Weekdays(byteArrayOf(1, 3, 5)))
                addItem(shopping.id, "Yaourts nature", "8")
                addItem(shopping.id, "Liquide vaisselle", null)
                listOf("Lait", "Café").forEach { setChecked(addItem(shopping.id, it, null).id, true) }
                val suitcase = createList("Valise week-end", ListKind.TEMPLATE, "blue", "suitcase")
                addItem(suitcase.id, "Chargeur", null)
                val morning = createList("Routine du matin", ListKind.ROUTINE, "orange", "sun")
                setChecked(addItem(morning.id, "Boire un verre d’eau", null).id, true)
                addItem(morning.id, "Étirements", null)
                val evening = createList("Routine du soir", ListKind.ROUTINE, "purple", "book")
                setChecked(addItem(evening.id, "Préparer le sac", null).id, true)
                val home = createList("Maison", ListKind.SIMPLE, "red", "home")
                val plants = addItem(home.id, "Arroser les plantes", null)
                val past = LocalDateTime.now().plusHours(1)
                setReminder(home.id, plants.id, past.toString(), Repeat.Never)
                // Le début de journée est fixé pour que l'écran ne dépende pas de l'heure du test.
                val soon = LocalDateTime.now().plusHours(3)
                setDayStart(LocalDateTime.now().minusHours(1).let { it.hour * 60 + it.minute }.toUInt())
                setReminder(home.id, addItem(home.id, "Sortir les poubelles", null).id, soon.toString(), Repeat.Never)
                createList("Lectures", ListKind.SIMPLE, "purple", "book")
            }
        }
        // Le cœur ne montre en retard que les rappels créés avant leur heure.
        (ui.activity.application as TempoMoiApp).reminders.clock = { System.currentTimeMillis() + 2 * 3_600_000 }
        ui.runOnUiThread { ViewModelProvider(ui.activity)[AppViewModel::class.java].reload() }
        save("lists-$name", "Courses")

        ui.onNodeWithContentDescription("Nouvelle liste").performClick()
        save("new-list-$name", "Icône")
        ui.onNode(hasSetTextAction()).performTextInput("Pharmacie")
        ui.onNodeWithText("Enregistrer").performScrollTo().performClick()
        save("empty-list-$name", "Rien à faire ici")
        ui.onNodeWithContentDescription("Retour").performClick()
        ui.waitUntilAtLeastOneExists(hasText("Courses"), 5_000)

        ui.onNodeWithText("Courses").performClick()
        save("detail-$name", "Tomates")
        ui.onNodeWithText("Tomates").performTouchInput { longClick() }
        save("edit-item-$name", "Quantité")
        ui.onNodeWithText("Ajouter un rappel").performScrollTo().performClick()
        ui.waitUntilAtLeastOneExists(hasText("Jours de la semaine"), 5_000)
        ui.onNodeWithText("Jours de la semaine").performScrollTo().performClick()
        save("reminder-$name", "Répéter")
        ui.onNodeWithText("Heure").performScrollTo().performClick()
        save("time-$name", "OK")
        ui.onNodeWithText("Annuler").performClick()
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
            model.close()
            model.show(Tab.TODAY)
        }
        ui.waitUntilDoesNotExist(hasText("Répéter"), 5_000)
        save("today-$name", "Routines")
        ui.onNodeWithContentDescription("Réglages").performClick()
        save("settings-$name", "Début de journée")
        ui.onNodeWithText("Importer un fichier").performScrollTo()
        save("settings-bottom-$name", "Importer un fichier")
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
            model.open(model.state.value.lists!!.single { it.name == "Valise week-end" }.id)
        }
        ui.waitUntilDoesNotExist(hasText("Début de journée"), 5_000)
        save("template-$name", "Utiliser ce modèle")

        runBlocking {
            (ui.activity.application as TempoMoiApp).run {
                storage.run { setGameSettings(gameSettings().copy(enabled = true), reminders.zone, reminders.clock()) }
            }
        }
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
            model.close()
            model.show(Tab.TODAY)
            model.reload()
        }
        save("game-today-$name", "Encore 3 tâches pour le battre.")
        ui.onNodeWithContentDescription("Réglages").performClick()
        save("game-settings-$name", "Tâches par jour")
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
            model.open(model.state.value.lists!!.single { it.name == "Routine du matin" }.id)
        }
        save("game-detail-$name", "Étirements")
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppViewModel::class.java]
            model.state.value.detail!!.items.first { !it.checked }.let { model.setChecked(it.id, true) }
            model.close()
            model.show(Tab.GAME)
        }
        save("game-$name", "10 points")
        adventure(name)
    }

    /** Plus loin dans la partie : dans la forêt, face au gardien, avec un compagnon habillé. */
    private fun adventure(name: String) {
        runBlocking {
            (ui.activity.application as TempoMoiApp).run {
                storage.run {
                    val chores = createList("Ménage", ListKind.ROUTINE, "blue", "home")
                    List(300) { addItem(chores.id, "Tâche $it", null) }.forEach { setChecked(it.id, true) }
                    val settings = gameSettings()
                    setGameSettings(settings.copy(stepCost = 50u, guardians = false), reminders.zone, reminders.clock())
                    repeat(9) { advance(reminders.zone, reminders.clock()) }
                    setGameSettings(settings.copy(stepCost = 50u), reminders.zone, reminders.clock())
                    setCompanion("Pixel", "purple")
                    listOf("glasses", "cape", "sword", "crown").forEach { buyGear(it, reminders.zone, reminders.clock()) }
                    startFocus(reminders.zone, reminders.clock())
                }
            }
        }
        ui.runOnUiThread { ViewModelProvider(ui.activity)[AppViewModel::class.java].reload() }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Forêt des Distractions"))
        save("adventure-$name", "Forêt des Distractions")
        if (name == "light") zones()
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Pixel"))
        ui.onNodeWithText("Pixel").performClick()
        save("companion-$name", "Équipement")
    }

    /** Le décor des zones suivantes. */
    private fun zones() {
        val app = ui.activity.application as TempoMoiApp
        val names = listOf("Marais de la Flemme", "Montagnes du Report", "Volcan du Dernier Moment", "Château de la Procrastination")
        runBlocking { app.storage.run { setGameSettings(gameSettings().copy(guardians = false, stepCost = 50u), app.reminders.zone, app.reminders.clock()) } }
        names.forEachIndexed { index, zone ->
            runBlocking {
                app.storage.run { repeat(if (index == 0) 2 else 5) { advance(app.reminders.zone, app.reminders.clock()) } }
            }
            ui.runOnUiThread { ViewModelProvider(ui.activity)[AppViewModel::class.java].reload() }
            ui.waitUntil(5_000) {
                ViewModelProvider(ui.activity)[AppViewModel::class.java].state.value.game?.map?.zone?.toInt() == index + 2
            }
            ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(zone))
            save("zone-${index + 3}", zone)
        }
    }

    private fun save(name: String, awaited: String) {
        ui.waitUntilAtLeastOneExists(hasText(awaited), 5_000)
        ui.waitForIdle()
        val node = ui.onNode(isRoot() and hasAnyDescendant(hasText(awaited))).fetchSemanticsNode()
        // captureToImage ne sait pas viser la fenêtre des feuilles de saisie.
        val unmerged = ui.onNode(isRoot() and hasAnyDescendant(hasText(awaited)), useUnmergedTree = true).fetchSemanticsNode()
        val view = (node.root as ViewRootForTest).view.rootView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(image)) }
        problems += accessibilityProblems(node, unmerged, image, ui.density).map { "$name : $it" }
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
