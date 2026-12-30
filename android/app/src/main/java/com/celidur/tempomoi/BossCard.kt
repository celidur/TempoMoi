package com.celidur.tempomoi

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uniffi.tempomoi_ffi.Bite
import uniffi.tempomoi_ffi.Game
import uniffi.tempomoi_ffi.Loot

/** Du lundi au dimanche, comme dans docs/INTERFACE.md. */
val bossColors =
    listOf(0xFFC9184A, 0xFF0A9396, 0xFFD00000, 0xFF5A189A, 0xFFBC4749, 0xFF3D5A80, 0xFF7B2CBF).map(::Color)

val Game.left: Int get() = (goalToday.toInt() - doneToday.toInt()).coerceAtLeast(0)

@Composable
fun points(count: Int) = pluralStringResource(R.plurals.points, count, count)

@Composable
fun BossCard(game: Game, modifier: Modifier = Modifier, compact: Boolean = false, onClick: (() -> Unit)? = null) {
    val content = @Composable {
        Row(
            Modifier.padding(if (compact) 10.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Boss(game, Modifier.size(if (compact) 44.dp else 80.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(
                    stringArrayResource(R.array.bosses)[game.boss.toInt() - 1],
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!game.defeated) {
                    val life by animateFloatAsState(game.left / game.goalToday.toFloat(), label = "life")
                    LinearProgressIndicator(
                        { life },
                        // Le texte dit déjà combien de tâches il reste.
                        Modifier.fillMaxWidth().clearAndSetSemantics {},
                        color = accent("red"),
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        drawStopIndicator = {},
                    )
                }
                val status = when {
                    !game.defeated -> pluralStringResource(R.plurals.boss_left, game.left, game.left)
                    game.settings.losses -> stringResource(R.string.boss_beaten)
                    else -> stringResource(R.string.boss_beaten_safe)
                }
                Text(
                    status,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                val threat = game.threat.toInt()
                if (threat > 0 && !compact) Text(
                    pluralStringResource(R.plurals.boss_threat, threat, threat),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!compact) game.lootText()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
    val (shape, color) = MaterialTheme.shapes.large to MaterialTheme.colorScheme.surfaceContainer
    if (onClick == null) Surface(modifier.fillMaxWidth(), shape, color, content = content)
    else Surface(onClick, modifier.fillMaxWidth(), shape = shape, color = color, content = content)
}

/** Ce que le boss a laissé, ou ce que gardent les butins d'avant. */
@Composable
private fun Game.lootText(): String? {
    val loot = loot ?: return null
    return when (loot.found) {
        Loot.TREASURE -> loot.treasure.toInt().let { pluralStringResource(R.plurals.loot_treasure, it, it) }
        Loot.SHIELD -> stringResource(R.string.loot_shield)
        Loot.POTION -> stringResource(R.string.loot_potion)
        null -> when {
            defeated -> null
            settings.losses && loot.shields > 0u -> stringResource(R.string.loot_shielded)
            loot.headStart -> stringResource(R.string.loot_head_start)
            else -> null
        }
    }
}

/** Tremble quand une tâche de plus est faite, même si elle l'a été sur un autre écran. */
@Composable
private fun Boss(game: Game, modifier: Modifier) {
    val done = game.doneToday.toInt()
    var seen by rememberSaveable { mutableIntStateOf(done) }
    val shake = remember { Animatable(0f) }
    val hit = remember { Animatable(1f) }
    LaunchedEffect(done) {
        val struck = done > seen
        seen = done
        if (!struck) return@LaunchedEffect
        launch {
            hit.snapTo(0f)
            hit.animateTo(1f, tween(900))
        }
        shake.animateTo(0f, keyframes {
            durationMillis = 500
            -7f at 75
            7f at 175
            -5f at 275
            4f at 375
        })
    }
    Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.TopEnd) {
        Canvas(
            Modifier.matchParentSize().graphicsLayer {
                translationX = shake.value.dp.toPx()
                rotationZ = shake.value
            },
        ) { drawBoss(bossColors[game.boss.toInt() - 1], game.defeated, tired = game.left == 1) }
        if (hit.value < 1f) Text(
            "−1",
            Modifier.graphicsLayer {
                translationY = -28.dp.toPx() * hit.value
                alpha = 1 - hit.value
            },
            color = accent("red"),
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleLarge,
        )
    }
}

val ink = Color(0xFF231942)

/** Dessin dans un carré de 100 sur 100. */
fun DrawScope.drawBoss(color: Color, beaten: Boolean, tired: Boolean) = scale(size.minDimension / 100, Offset.Zero) {
    val line = Stroke(4f, cap = StrokeCap.Round)
    val horns = Path().apply {
        moveTo(20f, 36f); quadraticTo(8f, 18f, 20f, 6f); quadraticTo(28f, 18f, 40f, 24f); close()
        moveTo(80f, 36f); quadraticTo(92f, 18f, 80f, 6f); quadraticTo(72f, 18f, 60f, 24f); close()
    }
    drawPath(horns, Color(0xFFFFCF33))
    drawPath(horns, ink, style = Stroke(2.5f))
    drawPath(
        Path().apply {
            moveTo(50f, 18f)
            cubicTo(76f, 18f, 90f, 34f, 90f, 56f)
            cubicTo(90f, 82f, 78f, 94f, 50f, 94f)
            cubicTo(22f, 94f, 10f, 82f, 10f, 56f)
            cubicTo(10f, 34f, 24f, 18f, 50f, 18f)
        },
        color,
    )
    for (x in listOf(35f, 65f)) {
        if (beaten) {
            drawLine(ink, Offset(x - 6, 41f), Offset(x + 6, 53f), 4f, StrokeCap.Round)
            drawLine(ink, Offset(x + 6, 41f), Offset(x - 6, 53f), 4f, StrokeCap.Round)
        } else {
            val inward = if (x < 50) 1 else -1
            drawCircle(Color.White, 9f, Offset(x, 47f))
            drawCircle(ink, 4.5f, Offset(x + 2 * inward, 48f))
            // Sourcils fâchés, ou inquiets au dernier coup.
            val (outer, inner) = if (tired) 35f to 29f else 30f to 37f
            drawLine(ink, Offset(x - 12 * inward, outer), Offset(x + 8 * inward, inner), 5f, StrokeCap.Round)
        }
    }
    when {
        beaten -> drawPath(
            Path().apply { moveTo(34f, 74f); quadraticTo(42f, 66f, 50f, 74f); quadraticTo(58f, 82f, 66f, 74f) },
            ink,
            style = line,
        )
        tired -> drawOval(ink, Offset(41f, 67f), Size(18f, 14f))
        else -> {
            drawPath(Path().apply { moveTo(28f, 67f); lineTo(72f, 67f); quadraticTo(68f, 84f, 50f, 84f); quadraticTo(32f, 84f, 28f, 67f) }, ink)
            for (x in listOf(34f, 46f, 58f)) {
                drawPath(Path().apply { moveTo(x, 67f); lineTo(x + 4, 74f); lineTo(x + 8, 67f); close() }, Color.White)
            }
        }
    }
}

@Composable
fun BiteCard(bite: Bite, modifier: Modifier, onDismiss: () -> Unit) = Surface(
    modifier.fillMaxWidth(),
    MaterialTheme.shapes.large,
    MaterialTheme.colorScheme.surfaceContainer,
) {
    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val points = bite.points.toInt()
        Text(pluralStringResource(R.plurals.bite, points, points), Modifier.weight(1f).padding(vertical = 12.dp))
        TextButton(onDismiss) { Text(stringResource(R.string.understood)) }
    }
}
