package com.celidur.tempomoi

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels { AppViewModel.Factory }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        (base.applicationContext as TempoMoiApp).appearance.override()?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openFrom(intent)
        setContent { TempoMoiTheme { App(model) } }
        keepSplashUntilLoaded()
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.whileVisible() } }
        if (!Appearance.followedBySystem) lifecycleScope.launch {
            (application as TempoMoiApp).appearance.theme.drop(1).collect { recreate() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** Ouvre la liste de la notification touchée, sauf au retour depuis les apps récentes. */
    private fun openFrom(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.getStringExtra(LIST_ID)?.let(model::open)
        val reminderId = intent.getStringExtra(AlertReceiver.REMINDER_ID) ?: return
        val occurrence = intent.getStringExtra(AlertReceiver.OCCURRENCE) ?: return
        // Android ne retire pas lui-même la notification d'un service.
        (application as TempoMoiApp).reminders.dismiss(reminderId, occurrence)
    }

    private fun keepSplashUntilLoaded() {
        val observer = window.decorView.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val loaded = model.state.value.let { it.lists != null || it.loadFailed }
                if (loaded) window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                return loaded
            }
        })
    }

    companion object {
        const val LIST_ID = "listId"
    }
}

@Composable
fun App(model: AppViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val screens = rememberSaveableStateHolder()

    state.message?.let { message ->
        val resources = LocalResources.current
        val openSettings = rememberSettingsLauncher()
        LaunchedEffect(message) {
            val text = message.count?.let { resources.getQuantityString(message.text, it, it) }
                ?: resources.getString(message.text)
            val action = when {
                message.undo != null -> resources.getString(R.string.undo)
                message.settings != null -> resources.getString(R.string.open_settings)
                else -> null
            }
            val result = snackbar.showSnackbar(text, action, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) {
                message.settings?.let(openSettings)
                model.undo(message)
            } else {
                model.dismiss(message)
            }
        }
    }

    AlertPermissions(state.permissionStep, model)
    state.backupResult?.let { BackupDialog(it, model::endBackup) }

    BackHandler(enabled = state.openId != null || state.tab != Tab.TODAY) {
        if (state.openId != null) model.close() else model.show(Tab.TODAY)
    }

    AnimatedContent(
        targetState = Screen(state.openId, if (state.tab == Tab.GAME && !state.playing) Tab.TODAY else state.tab),
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        transitionSpec = {
            val direction = if (targetState.openId != null) 1 else -1
            if (targetState.openId == initialState.openId) fadeIn() togetherWith fadeOut()
            else (slideInHorizontally { direction * it / 8 } + fadeIn()) togetherWith
                (slideOutHorizontally { -direction * it / 8 } + fadeOut())
        },
        label = "screen",
    ) { (openId, tab) ->
        screens.SaveableStateProvider(openId ?: tab.name) {
            when {
                state.loadFailed -> LoadError(model::reload)
                state.lists == null -> Box(Modifier.fillMaxSize())
                openId == null && tab == Tab.TODAY -> TodayScreen(state, model, snackbar)
                openId == null && tab == Tab.GAME -> GameScreen(state, model, snackbar)
                openId == null -> ListsScreen(state.lists.orEmpty(), state, model, snackbar)
                else -> DetailScreen(
                    list = state.lists?.find { it.id == openId } ?: state.detail?.list?.takeIf { it.id == openId },
                    items = state.detail?.takeIf { it.list.id == openId }?.items,
                    state = state,
                    model = model,
                    snackbar = snackbar,
                )
            }
        }
    }
}

private data class Screen(val openId: String?, val tab: Tab)

@Composable
fun TabBar(selected: Tab, playing: Boolean, onSelect: (Tab) -> Unit) = NavigationBar {
    Tab.entries.filter { it != Tab.GAME || playing }.forEach {
        NavigationBarItem(
            it == selected,
            { onSelect(it) },
            { Icon(painterResource(it.icon), null) },
            label = {
                // Trois onglets en très grand texte : le mot rétrécit au lieu d'être coupé.
                Text(
                    stringResource(it.label),
                    autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 12.sp),
                    maxLines = 1,
                )
            },
        )
    }
}
