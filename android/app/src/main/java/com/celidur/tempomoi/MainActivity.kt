package com.celidur.tempomoi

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels { AppViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { TempoMoiTheme { App(model) } }
        keepSplashUntilLoaded()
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
}

@Composable
fun App(model: AppViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val screens = rememberSaveableStateHolder()

    state.message?.let { message ->
        val resources = LocalResources.current
        LaunchedEffect(message) {
            val text = message.count?.let { resources.getQuantityString(message.text, it, it) }
                ?: resources.getString(message.text)
            val action = message.undo?.let { resources.getString(R.string.undo) }
            val result = snackbar.showSnackbar(text, action, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) model.undo(message) else model.dismiss(message)
        }
    }

    BackHandler(enabled = state.openId != null, onBack = model::close)

    AnimatedContent(
        targetState = state.openId,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        transitionSpec = {
            val direction = if (targetState != null) 1 else -1
            (slideInHorizontally { direction * it / 8 } + fadeIn()) togetherWith
                (slideOutHorizontally { -direction * it / 8 } + fadeOut())
        },
        label = "screen",
    ) { openId ->
        screens.SaveableStateProvider(openId ?: "lists") {
            when {
                state.loadFailed -> LoadError(model::reload)
                state.lists == null -> Box(Modifier.fillMaxSize())
                openId == null -> ListsScreen(state.lists.orEmpty(), model, snackbar)
                else -> DetailScreen(
                    list = state.lists?.find { it.id == openId } ?: state.detail?.list?.takeIf { it.id == openId },
                    items = state.detail?.takeIf { it.list.id == openId }?.items,
                    model = model,
                    snackbar = snackbar,
                )
            }
        }
    }
}
