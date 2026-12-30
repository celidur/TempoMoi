package com.celidur.tempomoi

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import uniffi.tempomoi_ffi.ListKind

/** Couleurs et icônes de docs/INTERFACE.md, sous leur nom neutre. */
class ListColor(val label: Int, val light: Color, val dark: Color)

class ListIcon(val label: Int, val drawable: Int)

class KindStyle(val label: Int, val color: String, val icon: String)

val listColors = linkedMapOf(
    "blue" to ListColor(R.string.blue, Color(0xFF2F6FDE), Color(0xFF7FA8F5)),
    "green" to ListColor(R.string.green, Color(0xFF2E8B57), Color(0xFF6CC592)),
    "orange" to ListColor(R.string.orange, Color(0xFFD9731A), Color(0xFFF2A35E)),
    "red" to ListColor(R.string.red, Color(0xFFD0453E), Color(0xFFF08A84)),
    "purple" to ListColor(R.string.purple, Color(0xFF7A54C7), Color(0xFFB59AF0)),
    "gray" to ListColor(R.string.gray, Color(0xFF66707A), Color(0xFFA6AFB8)),
)

val listIcons = linkedMapOf(
    "list" to ListIcon(R.string.icon_list, R.drawable.ic_list),
    "cart" to ListIcon(R.string.icon_cart, R.drawable.ic_cart),
    "suitcase" to ListIcon(R.string.icon_suitcase, R.drawable.ic_suitcase),
    "sun" to ListIcon(R.string.icon_sun, R.drawable.ic_sun),
    "home" to ListIcon(R.string.icon_home, R.drawable.ic_home),
    "heart" to ListIcon(R.string.icon_heart, R.drawable.ic_heart),
    "book" to ListIcon(R.string.icon_book, R.drawable.ic_book),
    "star" to ListIcon(R.string.icon_star, R.drawable.ic_star),
)

val ListKind.style
    get() = when (this) {
        ListKind.SIMPLE -> KindStyle(R.string.kind_simple, "green", "cart")
        ListKind.TEMPLATE -> KindStyle(R.string.kind_template, "blue", "suitcase")
        ListKind.ROUTINE -> KindStyle(R.string.kind_routine, "orange", "sun")
    }

@Composable
@ReadOnlyComposable
fun accent(name: String): Color =
    (listColors[name] ?: listColors.getValue("blue")).let { if (isSystemInDarkTheme()) it.dark else it.light }

fun iconFor(name: String): Int = (listIcons[name] ?: listIcons.getValue("list")).drawable

private val light = lightColorScheme(
    // Un peu plus foncé que le bleu des listes : il sert aussi à de petits textes.
    primary = Color(0xFF2A66D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7FB),
    onPrimaryContainer = Color(0xFF12387D),
    secondaryContainer = Color(0xFFDCE7FB),
    onSecondaryContainer = Color(0xFF12387D),
    error = Color(0xFFC23A33),
    onError = Color.White,
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF1A1D21),
    surface = Color(0xFFF6F7F9),
    onSurface = Color(0xFF1A1D21),
    onSurfaceVariant = Color(0xFF5B636C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFECEEF1),
    surfaceContainerHighest = Color(0xFFE6E9ED),
    outline = Color(0xFF858D96),
    outlineVariant = Color(0xFFDDE1E6),
    inverseSurface = Color(0xFF2B2F34),
    inverseOnSurface = Color(0xFFF3F4F6),
    inversePrimary = Color(0xFF9DBDF9),
)

private val dark = darkColorScheme(
    primary = Color(0xFF7FA8F5),
    onPrimary = Color(0xFF0C2145),
    primaryContainer = Color(0xFF22365C),
    onPrimaryContainer = Color(0xFFD6E3FC),
    secondaryContainer = Color(0xFF22365C),
    onSecondaryContainer = Color(0xFFD6E3FC),
    error = Color(0xFFF08A84),
    onError = Color(0xFF3B0B08),
    background = Color(0xFF111316),
    onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF111316),
    onSurface = Color(0xFFE8EAED),
    onSurfaceVariant = Color(0xFFA6AFB8),
    surfaceContainerLowest = Color(0xFF0C0E10),
    surfaceContainerLow = Color(0xFF1B1E22),
    surfaceContainer = Color(0xFF1B1E22),
    surfaceContainerHigh = Color(0xFF25292E),
    surfaceContainerHighest = Color(0xFF2E3339),
    outline = Color(0xFF7C858E),
    outlineVariant = Color(0xFF343A41),
    inverseSurface = Color(0xFFE8EAED),
    inverseOnSurface = Color(0xFF1A1D21),
    inversePrimary = Color(0xFF1F5DC7),
)

@Composable
fun TempoMoiTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
