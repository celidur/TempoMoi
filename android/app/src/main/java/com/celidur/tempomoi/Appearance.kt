package com.celidur.tempomoi

import android.annotation.SuppressLint
import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.edit
import androidx.core.content.getSystemService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.tempomoi_ffi.Theme

/**
 * Applique le thème choisi. La base Rust fait foi, mais elle s'ouvre trop tard pour le premier affichage :
 * Android 12 et plus retient lui-même ce choix, les versions d'avant en gardent ici une copie.
 */
class Appearance(private val app: Application) {
    private val copy by lazy { app.getSharedPreferences("appearance", Context.MODE_PRIVATE) }
    private val _theme by lazy {
        MutableStateFlow(Theme.entries.find { it.name == copy.getString(THEME, null) } ?: Theme.SYSTEM)
    }
    private var applied: Theme? = null

    /** Avant Android 12 seulement : l'écran se recrée quand cette valeur change. */
    val theme by lazy { _theme.asStateFlow() }

    // `applied` repart de zéro à chaque lancement : une sauvegarde restaurée sur un autre téléphone est ainsi suivie.
    @SuppressLint("NewApi")
    fun apply(theme: Theme) {
        if (theme == applied) return
        applied = theme
        if (followedBySystem) {
            app.getSystemService<UiModeManager>()!!.setApplicationNightMode(
                when (theme) {
                    Theme.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    Theme.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    Theme.DARK -> UiModeManager.MODE_NIGHT_YES
                },
            )
        } else {
            copy.edit { putString(THEME, theme.name) }
            _theme.value = theme
        }
    }

    /** Ce qui remplace la configuration du téléphone, ou `null` pour la suivre. */
    fun override(): Configuration? {
        if (followedBySystem) return null
        val night = when (_theme.value) {
            Theme.SYSTEM -> return null
            Theme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            Theme.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        // Une taille de texte à zéro veut dire « pas de changement ».
        return Configuration().apply {
            fontScale = 0f
            uiMode = night
        }
    }

    companion object {
        private const val THEME = "theme"
        val followedBySystem get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}
