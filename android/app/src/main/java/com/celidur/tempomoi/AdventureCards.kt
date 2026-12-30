package com.celidur.tempomoi

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import uniffi.tempomoi_ffi.Pet
import uniffi.tempomoi_ffi.Focus
import uniffi.tempomoi_ffi.GameMap
import uniffi.tempomoi_ffi.Gear

// Compagnon

@Composable
private fun Pet.title() = name.ifEmpty { stringResource(R.string.companion) }

@Composable
fun CompanionHeader(companion: Pet, points: Int, onClick: () -> Unit) = Surface(
    onClick,
    Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surface,
) {
    Row(
        Modifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompanionFigure(companion, Modifier.size(88.dp))
        Column(Modifier.weight(1f)) {
            Text(points(points), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(companion.title(), style = MaterialTheme.typography.titleMedium)
            Text(
                growth(companion),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun growth(companion: Pet): String {
    val left = companion.nextStage?.toInt() ?: return stringResource(R.string.companion_grown)
    val text = if (companion.stage.toInt() == 0) R.plurals.companion_hatch else R.plurals.companion_grow
    return pluralStringResource(text, left, left)
}

@Composable
private fun CompanionFigure(companion: Pet, modifier: Modifier) {
    val color = accent(companion.color)
    Canvas(modifier.clearAndSetSemantics {}) { drawCompanion(color, companion.stage.toInt(), companion.worn) }
}

private val Pet.worn get() = gear.filter(Gear::worn).map(Gear::id)

@Composable
fun CompanionSheet(companion: Pet, points: UInt, model: AppViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(companion.name) }
    var color by rememberSaveable { mutableStateOf(companion.color) }
    FormSheet(stringResource(R.string.companion), onDismiss) { close ->
        CompanionFigure(companion.copy(color = color), Modifier.size(120.dp).align(Alignment.CenterHorizontally))
        OutlinedTextField(
            name,
            { name = it.take(20) },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.name)) },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            singleLine = true,
        )
        ColorChoices(color) { color = it }
        Column {
            Text(
                stringResource(R.string.gear),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
            )
            companion.gear.forEach { GearRow(it, points, model) }
        }
        SaveButton(true) {
            model.setCompanion(name, color)
            close()
        }
    }
}

private val gearNames = mapOf(
    "glasses" to R.string.gear_glasses,
    "hat" to R.string.gear_hat,
    "cape" to R.string.gear_cape,
    "sword" to R.string.gear_sword,
    "crown" to R.string.gear_crown,
)

@Composable
private fun GearRow(gear: Gear, points: UInt, model: AppViewModel) {
    val label = gearNames[gear.id] ?: return
    if (gear.owned) return SwitchRow(label, gear.worn) { model.wearGear(gear.id, it) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        val cost = points(gear.cost.toInt())
        val buy = "${stringResource(R.string.take_reward, stringResource(label))}, $cost"
        FilledTonalButton(
            { model.buyGear(gear.id) },
            Modifier.semantics { contentDescription = buy },
            enabled = points >= gear.cost,
        ) { Text(cost) }
    }
}

// Carte

private val zoneColors =
    listOf(0xFF9BDB6E, 0xFF3F9B5C, 0xFF5F8F86, 0xFFA9B6D6, 0xFFD9552F, 0xFF4B3B7C).map(::Color)

@Composable
private fun zoneName(zone: Int): String {
    val names = stringArrayResource(R.array.zones)
    return names.getOrNull(zone) ?: stringResource(R.string.zone_beyond, zone - names.size + 1)
}

@Composable
fun MapCard(map: GameMap, companion: Pet?, onAdvance: () -> Unit) = Surface(
    Modifier.fillMaxWidth(),
    MaterialTheme.shapes.large,
    MaterialTheme.colorScheme.surfaceContainer,
) {
    val zone = map.zone.toInt()
    val dark = isSystemInDarkTheme()
    val color = companion?.let { accent(it.color) } ?: accent("blue")
    Column {
        Canvas(Modifier.fillMaxWidth().aspectRatio(320f / 150).clipToBounds().clearAndSetSemantics {}) {
            scale(size.width / 320, Offset.Zero) { drawZone(map, companion, color) }
            if (dark) drawRect(Color.Black, alpha = 0.25f)
        }
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(zoneName(zone), style = MaterialTheme.typography.titleMedium)
            val guardian = map.guardian
            val (color, style) = MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.typography.bodyMedium
            Text(
                stringResource(R.string.map_step, map.step.toInt() + 1, map.steps.toInt()),
                color = color,
                style = style,
            )
            if (guardian != null) {
                val left = guardian.left.toInt()
                if (left > 0) {
                    val life by animateFloatAsState(left / guardian.life.toFloat(), label = "guardian")
                    LinearProgressIndicator(
                        { life },
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clearAndSetSemantics {},
                        color = accent("red"),
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        drawStopIndicator = {},
                    )
                    Text(pluralStringResource(R.plurals.guardian_left, left, left), color = color, style = style)
                    Text(
                        stringResource(R.string.guardian_reward, points(guardian.reward.toInt())),
                        color = color,
                        style = style,
                    )
                } else Text(stringResource(R.string.guardian_beaten), color = color, style = style)
            }
            if (guardian == null || guardian.left == 0u) FilledTonalButton(onAdvance, enabled = map.canAdvance) {
                Text(stringResource(R.string.map_advance, points(map.stepCost.toInt())))
            }
        }
    }
}

/** Bord du sol, le même que dans `drawZone`. */
private fun groundAt(x: Float): Float {
    val t = x % 160 / 160
    val (from, bend, to) = if (x < 160) Triple(84f, 66f, 82f) else Triple(82f, 98f, 78f)
    return (1 - t) * (1 - t) * from + 2 * t * (1 - t) * bend + t * t * to
}

/** Un décor large s'enfonce plus : le sol, dessiné devant, est en pente. */
private val sinking = listOf(3f, 8f, 6f, 14f, 14f, 8f)

/** Dessin de 320 sur 150. Les mêmes formes que sur iPhone. */
private fun DrawScope.drawZone(map: GameMap, companion: Pet?, color: Color) {
    val zone = map.zone.toInt().coerceAtMost(zoneColors.lastIndex)
    val base = zoneColors[zone]
    val far = mix(base, ink, 0.18f)
    val near = mix(base, ink, 0.32f)
    drawRect(mix(base, Color.White, 0.55f), size = Size(320f, 150f))
    for (i in 0..5) drawScenery(zone, 20f + 58 * i, groundAt(20f + 58 * i) + sinking[zone], far)
    drawPath(
        Path().apply {
            moveTo(0f, 84f); quadraticTo(80f, 66f, 160f, 82f); quadraticTo(240f, 98f, 320f, 78f)
            lineTo(320f, 150f); lineTo(0f, 150f); close()
        },
        base,
    )
    val stops = List(map.steps.toInt()) { Offset(32f + 64 * it, listOf(122f, 114f, 126f, 112f, 120f)[it % 5]) }
    val path = Path().apply {
        moveTo(-10f, 118f)
        stops.forEach { lineTo(it.x, it.y) }
        lineTo(330f, 116f)
    }
    drawPath(path, near, style = Stroke(4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 7f))))
    val here = map.step.toInt()
    stops.forEachIndexed { index, stop ->
        drawCircle(near, 9f, stop)
        drawCircle(if (index <= here) Color(0xFFFFCF33) else Color.White, 6f, stop)
    }
    // Le gardien attend sur la dernière case, et s'écarte quand il est battu.
    val guardian = map.guardian
    if (map.zone.toInt() >= 0 && (guardian != null || here < stops.lastIndex)) {
        val spot = stops.last()
        if (guardian?.left != 0u) figure(spot + Offset(if (guardian == null) 0f else 12f, 0f), 46f) {
            drawBoss(bossColors[map.zone.toInt() % 7], false, tired = guardian?.left == 1u)
        }
    }
    val spot = stops[here] + Offset(if (guardian != null && guardian.left > 0u) -34f else 0f, 0f)
    figure(spot, 50f) { drawCompanion(color, companion?.stage?.toInt() ?: 1, companion?.worn.orEmpty()) }
}

/** Un dessin carré posé debout sur `spot`. */
private fun DrawScope.figure(spot: Offset, side: Float, draw: DrawScope.() -> Unit) {
    val box = size
    translate(spot.x - side / 2, spot.y - side) {
        inset(0f, 0f, box.width - side, box.height - side) { draw() }
    }
}

private fun DrawScope.drawScenery(zone: Int, x: Float, y: Float, color: Color) {
    fun triangle(half: Float, height: Float, tint: Color = color, top: Float = y - height) = drawPath(
        Path().apply { moveTo(x, top); lineTo(x + half, top + height); lineTo(x - half, top + height); close() },
        tint,
    )
    when (zone) {
        0 -> {
            drawLine(color, Offset(x, y), Offset(x, y - 20), 2f)
            for ((dx, dy) in listOf(-5f to 0f, 5f to 0f, 0f to -5f, 0f to 5f)) drawCircle(Color.White, 4f, Offset(x + dx, y - 22 + dy))
            drawCircle(Color(0xFFFFCF33), 3.5f, Offset(x, y - 22))
        }
        1 -> { triangle(18f, 34f); triangle(14f, 28f, top = y - 50) }
        2 -> for (dx in listOf(-8f, 0f, 8f)) {
            drawLine(color, Offset(x + dx, y), Offset(x + dx * 1.4f, y - 30 - dx), 2.5f)
            drawOval(color, Offset(x + dx * 1.4f - 3, y - 42 - dx), Size(6f, 14f))
        }
        3 -> { triangle(36f, 58f); triangle(11f, 18f, Color.White, y - 58) }
        4 -> { triangle(34f, 48f); drawOval(Color(0xFFFFCF33), Offset(x - 8, y - 46), Size(16f, 8f)) }
        else -> {
            drawRect(color, Offset(x - 13, y - 46), Size(26f, 50f))
            for (dx in listOf(-13f, -4f, 5f)) drawRect(color, Offset(x + dx, y - 53), Size(8f, 8f))
            drawRoundRect(Color(0xFFFFCF33), Offset(x - 4, y - 34), Size(8f, 12f), CornerRadius(4f))
        }
    }
}

private fun mix(a: Color, b: Color, part: Float) = Color(
    a.red + (b.red - a.red) * part,
    a.green + (b.green - a.green) * part,
    a.blue + (b.blue - a.blue) * part,
)

/** Dessin dans un carré de 100 sur 100. */
private fun DrawScope.drawCompanion(color: Color, stage: Int, worn: List<String>) =
    scale(size.minDimension / 100, Offset.Zero) {
        // Un petit est plus petit, les pieds au même endroit.
        scale(if (stage == 1) 0.82f else 1f, Offset(50f, 96f)) { drawGrown(color, stage, worn) }
    }

private fun DrawScope.drawGrown(color: Color, stage: Int, worn: List<String>) {
    val gold = Color(0xFFFFCF33)
    if ("cape" in worn) drawPath(
        Path().apply {
            moveTo(30f, 50f); quadraticTo(14f, 70f, 8f, 92f); quadraticTo(50f, 98f, 92f, 92f)
            quadraticTo(86f, 70f, 70f, 50f); close()
        },
        Color(0xFFD00000),
    )
    if (stage == 0) {
        drawPath(
            Path().apply {
                moveTo(50f, 22f); cubicTo(68f, 22f, 80f, 50f, 80f, 66f); cubicTo(80f, 84f, 67f, 95f, 50f, 95f)
                cubicTo(33f, 95f, 20f, 84f, 20f, 66f); cubicTo(20f, 50f, 32f, 22f, 50f, 22f)
            },
            color,
        )
        for ((x, y, r) in listOf(Triple(34f, 46f, 5f), Triple(68f, 80f, 6f), Triple(32f, 80f, 4f), Triple(62f, 36f, 4f)))
            drawCircle(Color.White.copy(alpha = 0.55f), r, Offset(x, y))
    } else {
        if (stage == 2) for (side in listOf(-1, 1)) drawPath(
            Path().apply {
                moveTo(50f + 28 * side, 48f); lineTo(50f + 26 * side, 22f); lineTo(50f + 8 * side, 33f); close()
            },
            color,
        )
        for (x in listOf(37f, 63f)) drawOval(mix(color, ink, 0.35f), Offset(x - 10, 86f), Size(20f, 10f))
        drawCircle(color, 32f, Offset(50f, 60f))
        drawOval(Color.White.copy(alpha = 0.35f), Offset(34f, 66f), Size(32f, 22f))
    }
    for (x in listOf(39f, 61f)) {
        drawCircle(Color.White, 7.5f, Offset(x, 56f))
        drawCircle(ink, 4f, Offset(x, 57f))
    }
    drawPath(
        Path().apply { moveTo(43f, 69f); quadraticTo(50f, 77f, 57f, 69f) },
        ink,
        style = Stroke(3.5f, cap = StrokeCap.Round),
    )
    if ("glasses" in worn) {
        for (x in listOf(39f, 61f)) drawCircle(ink, 10f, Offset(x, 56f), style = Stroke(3f))
        drawLine(ink, Offset(49f, 56f), Offset(51f, 56f), 3f)
    }
    if ("hat" in worn) {
        drawPath(Path().apply { moveTo(32f, 30f); quadraticTo(34f, 6f, 50f, 6f); quadraticTo(66f, 6f, 68f, 30f); close() }, Color(0xFFE9B44C))
        drawRect(Color(0xFFD00000), Offset(32f, 23f), Size(36f, 6f))
        drawOval(Color(0xFFE9B44C), Offset(18f, 26f), Size(64f, 11f))
    }
    if ("crown" in worn) {
        val crown = Path().apply {
            moveTo(30f, 34f); lineTo(27f, 10f); lineTo(40f, 21f); lineTo(50f, 6f); lineTo(60f, 21f); lineTo(73f, 10f)
            lineTo(70f, 34f); close()
        }
        drawPath(crown, gold)
        drawPath(crown, ink, style = Stroke(2f))
    }
    if ("sword" in worn) {
        drawLine(Color(0xFF8D99AE), Offset(86f, 72f), Offset(92f, 34f), 6f, StrokeCap.Round)
        drawLine(gold, Offset(77f, 71f), Offset(95f, 74f), 5f, StrokeCap.Round)
        drawLine(ink, Offset(85f, 76f), Offset(84f, 84f), 5f, StrokeCap.Round)
    }
}

// Concentration

@Composable
fun FocusCard(focus: Focus, model: AppViewModel) = Surface(
    Modifier.fillMaxWidth(),
    MaterialTheme.shapes.large,
    MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.focus), style = MaterialTheme.typography.titleMedium)
        val end = focus.endsAt
        val (color, style) = MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.typography.bodyMedium
        if (end != null) {
            Text(timeLeft(end, model), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.focus_running), color = color, style = style)
            TextButton(model::cancelFocus) { Text(stringResource(R.string.focus_cancel)) }
        } else {
            val (minutes, count) = focus.minutes.toInt() to focus.doneToday.toInt()
            Text(
                stringResource(R.string.focus_text, minutes, points(focus.points.toInt())),
                color = color,
                style = style,
            )
            if (count > 0) Text(pluralStringResource(R.plurals.focus_done, count, count), color = color, style = style)
            FilledTonalButton(model::startFocus) { Text(stringResource(R.string.focus_start)) }
        }
    }
}

@Composable
private fun timeLeft(end: Long, model: AppViewModel): String {
    var now by remember(end) { mutableLongStateOf(model.now()) }
    LaunchedEffect(end) {
        while (now < end) {
            delay(((end - now - 1) % 1000 + 1).coerceAtLeast(20))
            now = model.now()
        }
        model.reload()
    }
    val seconds = ((end - now + 999) / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
