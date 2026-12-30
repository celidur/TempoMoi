package com.celidur.tempomoi

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.time.LocalDate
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

    private fun screens(name: String) {
        save("empty-$name", "Aucune liste")
        runBlocking {
            (ui.activity.application as TempoMoiApp).storage.run {
                val shopping = createList("Courses", ListKind.SIMPLE, "green", "cart")
                addItem(shopping.id, "Tomates", "1 kg")
                val bread = addItem(shopping.id, "Pain", null)
                updateItem(bread.id, "Pain", null, "Complet, tranché si possible")
                val tomorrow = LocalDate.now().plusDays(1)
                setReminder(shopping.id, null, tomorrow.atTime(18, 0).toString(), Repeat.Never)
                setReminder(shopping.id, bread.id, tomorrow.atTime(7, 30).toString(), Repeat.Weekdays(byteArrayOf(1, 3, 5)))
                addItem(shopping.id, "Yaourts nature", "8")
                addItem(shopping.id, "Liquide vaisselle", null)
                listOf("Lait", "Café").forEach { setChecked(addItem(shopping.id, it, null).id, true) }
                val suitcase = createList("Valise week-end", ListKind.TEMPLATE, "blue", "suitcase")
                addItem(suitcase.id, "Chargeur", null)
                val morning = createList("Routine du matin", ListKind.ROUTINE, "orange", "sun")
                setChecked(addItem(morning.id, "Boire un verre d’eau", null).id, true)
                createList("Lectures", ListKind.SIMPLE, "purple", "book")
            }
        }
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
        ui.onNodeWithText("Tomates").performClick()
        save("edit-item-$name", "Quantité")
        ui.onNodeWithText("Ajouter un rappel").performScrollTo().performClick()
        ui.waitUntilAtLeastOneExists(hasText("Jours de la semaine"), 5_000)
        ui.onNodeWithText("Jours de la semaine").performScrollTo().performClick()
        save("reminder-$name", "Répéter")
        ui.onNodeWithText("Heure").performScrollTo().performClick()
        save("time-$name", "OK")
    }

    private fun save(name: String, awaited: String) {
        ui.waitUntilAtLeastOneExists(hasText(awaited), 5_000)
        ui.waitForIdle()
        val node = ui.onNode(isRoot() and hasAnyDescendant(hasText(awaited))).fetchSemanticsNode()
        // captureToImage ne sait pas viser la fenêtre des feuilles de saisie.
        val view = (node.root as ViewRootForTest).view.rootView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(image)) }
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
