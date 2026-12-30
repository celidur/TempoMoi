package com.celidur.tempomoi

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.Store

/** Parcours complets : l'interface Compose et la vraie bibliothèque Rust, sans doublure. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class AppTest {
    @get:Rule
    val ui = createAndroidComposeRule<MainActivity>()

    private fun <T> core(block: Store.() -> T): T =
        runBlocking { (ui.activity.application as TempoMoiApp).storage.run(block) }

    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text), 5_000)

    private fun showLists() {
        ui.onNode(hasText("Listes") and isSelectable()).performClick()
    }

    private fun gone(text: String) = ui.waitUntilDoesNotExist(hasText(text), 5_000)

    private fun openList(vararg items: String): String {
        val id = core {
            val list = createList("Courses", ListKind.SIMPLE, "green", "cart")
            items.forEach { addItem(list.id, it, null) }
            list.id
        }
        ui.activityRule.scenario.recreate()
        reload()
        showLists()
        see("Courses")
        ui.onNodeWithText("Courses").performClick()
        ui.waitUntilAtLeastOneExists(hasSetTextAction(), 5_000)
        items.forEach(::see)
        return id
    }

    /** Relit la base après une écriture faite directement par le test. */
    private fun reload() = ui.runOnUiThread {
        ViewModelProvider(ui.activity)[AppViewModel::class.java].reload()
    }

    private fun items(listId: String) = core { list(listId).items }

    @Test
    fun createsAListFromTheEmptyState() {
        showLists()
        see("Aucune liste")
        ui.onNodeWithText("Créer une liste").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Valise")
        ui.onNodeWithText("Modèle").performClick()
        ui.onNodeWithText("Enregistrer").performClick()

        see("Rien à faire ici")
        val list = core { lists() }.single()
        assertEquals(listOf("Valise", ListKind.TEMPLATE, "blue", "suitcase"), listOf(list.name, list.kind, list.color, list.icon))
    }

    @Test
    fun addsItemsAndKeepsTheFieldFocused() {
        val id = openList()
        val field = ui.onNode(hasSetTextAction())
        field.performClick()
        for (text in listOf("Lait", "Pain")) {
            field.performTextInput(text)
            field.performImeAction()
            see(text)
            field.assertIsFocused()
        }
        see("0 sur 2")
        assertEquals(listOf("Lait", "Pain"), items(id).map { it.text })
    }

    @Test
    fun checksThenClearsThenRestores() {
        val id = openList("Lait", "Pain")
        ui.onNode(isToggleable() and hasText("Lait")).performClick().assertIsOn()
        see("1 sur 2")
        assertEquals(listOf("Pain" to false, "Lait" to true), items(id).map { it.text to it.checked })

        ui.onNodeWithText("Effacer").performClick()
        see("1 élément effacé")
        gone("Lait")
        ui.onNodeWithText("Annuler").performClick()
        see("Lait")
        assertEquals(2, items(id).size)
    }

    @Test
    fun swipesToDeleteThenRestores() {
        val id = openList("Lait", "Pain")
        ui.onNodeWithText("Lait").performTouchInput { swipeLeft() }
        see("Élément supprimé")
        gone("Lait")
        assertEquals(listOf("Pain"), items(id).map { it.text })

        ui.onNodeWithText("Annuler").performClick()
        see("Lait")
        assertEquals(listOf("Lait", "Pain"), items(id).map { it.text })
    }

    @Test
    fun editsAnItem() {
        val id = openList("Lait")
        ui.onNodeWithText("Lait").performTouchInput { longClick() }
        see("Modifier l’élément")
        ui.onNode(hasSetTextAction() and hasText("Lait")).performTextReplacement("Lait entier")
        ui.onNode(hasSetTextAction() and hasText("Quantité")).performTextInput("2 L")
        ui.onNodeWithText("Enregistrer").performClick()
        see("2 L")
        assertEquals(listOf("Lait entier" to "2 L"), items(id).map { it.text to it.quantity })
    }

    @Test
    fun dragsAnItemByItsHandle() {
        val id = openList("Lait", "Pain", "Œufs")
        val row = ui.onNodeWithText("Lait")
        row.performTouchInput { down(centerRight.copy(x = right + 24.dp.toPx())) }
        // Un geste par image, comme sur un vrai écran.
        repeat(12) { row.performTouchInput { moveBy(Offset(0f, 10.dp.toPx())) } }
        row.performTouchInput { up() }
        ui.waitUntil(5_000) { items(id).map { it.text } == listOf("Pain", "Œufs", "Lait") }
    }

    @Test
    fun reordersAndDeletesLists() {
        core { listOf("A", "B", "C").forEach { createList(it, ListKind.SIMPLE, "blue", "list") } }
        reload()
        showLists()
        see("C")
        ui.onNodeWithText("A").performTouchInput {
            down(center)
            advanceEventTime(1_000)
            repeat(10) { moveBy(Offset(0f, 10.dp.toPx())) }
            up()
        }
        ui.waitUntil(5_000) { core { lists() }.map { it.name } == listOf("B", "A", "C") }

        ui.onNodeWithContentDescription("Options de B").performClick()
        ui.onNodeWithText("Supprimer").performClick()
        see("Liste supprimée")
        gone("B")
        ui.onNodeWithText("Annuler").performClick()
        see("B")
        assertEquals(listOf("B", "A", "C"), core { lists() }.map { it.name })
    }

    @Test
    fun keepsTheOpenListAndDraftAfterRecreation() {
        openList("Lait")
        ui.onNode(hasSetTextAction()).performTextInput("Pai")
        ui.activityRule.scenario.recreate()
        see("Lait")
        ui.onNode(hasSetTextAction()).assertTextContains("Pai")
    }
}
