package com.celidur.tempomoi

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/**
 * Ce qui gênerait un lecteur d'écran, un très grand texte ou une vue faible sur l'écran affiché.
 * L'outil de Google ne sait pas lire Compose hors d'un téléphone.
 */
fun accessibilityProblems(merged: SemanticsNode, unmerged: SemanticsNode, image: Bitmap, density: Density): List<String> {
    val problems = mutableListOf<String>()
    merged.all().filter { SemanticsActions.OnClick in it.config && it.visible }.forEach { node ->
        val name = node.label()
        if (name.isBlank()) problems += "Bouton sans nom : ${node.boundsInWindow}"
        // Le doigt a droit à un peu plus que le dessin.
        val target = node.touchBoundsInRoot
        val least = with(density) { 48.dp.toPx() } - 1
        if (target.width < least || target.height < least) problems += "Trop petit à toucher : $name ${target.size / density.density}"
    }
    unmerged.all().filter { it.visible }.forEach { node ->
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val text = results.firstOrNull() ?: return@forEach
        val name = text.layoutInput.text.text
        if (name.isBlank()) return@forEach
        if (text.cut) problems += "Texte coupé : $name"
        if (generateSequence(node) { it.parent }.any { SemanticsProperties.Disabled in it.config }) return@forEach
        val contrast = image.contrast(node.boundsInWindow)
        val size = with(density) { text.layoutInput.style.fontSize.toDp() / fontScale }
        if (contrast < if (size >= 24.dp) 3.0 else 4.5) problems += "Contraste de %.2f : %s".format(contrast, name)
    }
    return problems
}

private fun SemanticsNode.all(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.all() }

/** En entier : un texte à moitié sorti d'une liste qui défile n'est pas une erreur. */
private val SemanticsNode.visible
    get() = boundsInRoot.let { it.width >= size.width - 1 && it.height >= size.height - 1 && size.width > 0 }

private fun SemanticsNode.label() = listOfNotNull(
    config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
    config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
    config.getOrNull(SemanticsProperties.EditableText)?.text,
).joinToString()

/** `hasVisualOverflow` se trompe ici d'une fraction de pixel. */
private val TextLayoutResult.cut
    get() = multiParagraph.height > size.height + 1 || (0..<lineCount).any {
        isLineEllipsized(it) || getLineRight(it) - getLineLeft(it) > size.width + 1
    }

/** Entre la couleur la plus répandue, le fond, et celle qui s'en éloigne le plus, le texte. */
private fun Bitmap.contrast(bounds: Rect): Double {
    val (left, top) = bounds.left.toInt().coerceAtLeast(0) to bounds.top.toInt().coerceAtLeast(0)
    val pixels = IntArray((minOf(bounds.right.toInt(), width) - left) * (minOf(bounds.bottom.toInt(), height) - top))
    val row = minOf(bounds.right.toInt(), width) - left
    getPixels(pixels, 0, row, left, top, row, pixels.size / row)
    val colors = pixels.asIterable().groupingBy { it }.eachCount()
    val back = Color(colors.maxBy { it.value }.key).luminance()
    return colors.keys.maxOf {
        val front = Color(it).luminance()
        (maxOf(front, back) + 0.05) / (minOf(front, back) + 0.05)
    }
}
