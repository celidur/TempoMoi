package com.celidur.tempomoi

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Glisser-déposer dans une LazyColumn dont les premiers éléments sont `source`.
 * L'ordre provisoire vit dans `items` ; `onMove` n'est appelé qu'au lâcher.
 */
class ReorderState<T : Any>(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private val source: () -> List<T>,
    private val keyOf: (T) -> String,
    private val onMove: (String, Int) -> Unit,
) {
    private var order by mutableStateOf<List<T>?>(null)
    private var draggedKey by mutableStateOf<String?>(null)
    private var top by mutableFloatStateOf(0f)

    val items: List<T> get() = order ?: source()

    fun isDragged(key: String) = draggedKey == key

    fun translation(key: String): Float =
        if (isDragged(key)) info(key)?.let { top - it.offset } ?: 0f else 0f

    fun start(key: String) {
        val info = info(key) ?: return
        if (draggedKey != null) return
        order = source()
        top = info.offset.toFloat()
        draggedKey = key
    }

    fun drag(key: String, delta: Float) {
        if (!isDragged(key)) return
        top += delta
        swap()
    }

    fun drop(key: String) {
        if (!isDragged(key)) return
        val index = items.indexOfFirst { keyOf(it) == key }
        if (index != source().indexOfFirst { keyOf(it) == key }) onMove(key, index)
        scope.launch {
            info(key)?.let { animate(top, it.offset.toFloat()) { value, _ -> top = value } }
            draggedKey = null
            order = null
        }
    }

    suspend fun scrollAtEdges() = snapshotFlow { overflow() }.collectLatest { overflow ->
        while (overflow != 0f && listState.scrollBy(overflow.coerceIn(-MAX_SCROLL, MAX_SCROLL)) != 0f) {
            withFrameNanos {}
            swap()
        }
    }

    private fun overflow(): Float {
        val info = draggedKey?.let(::info) ?: return 0f
        val layout = listState.layoutInfo
        val bottom = top + info.size - (layout.viewportEndOffset - layout.afterContentPadding)
        return if (top < 0) top else bottom.coerceAtLeast(0f)
    }

    private fun swap() {
        val key = draggedKey ?: return
        val dragged = info(key) ?: return
        val from = items.indexOfFirst { keyOf(it) == key }
        // La mise en page n'a pas encore suivi l'échange précédent.
        if (dragged.index != from) return
        val visible = listState.layoutInfo.visibleItemsInfo
        val bottom = top + dragged.size
        val target = visible.firstOrNull { it.index < from && top < it.middle }
            ?: visible.lastOrNull { it.index in from + 1..items.lastIndex && bottom > it.middle }
            ?: return
        order = items.moved(target.index) { keyOf(it) == key }
        // Sans cela, la liste défile pour suivre le premier élément visible quand il change de place.
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    }

    private fun info(key: String) = listState.layoutInfo.visibleItemsInfo.find { it.key == key }

    private val LazyListItemInfo.middle get() = offset + size / 2f

    private companion object {
        const val MAX_SCROLL = 24f
    }
}

@Composable
fun <T : Any> rememberReorderState(source: List<T>, keyOf: (T) -> String, onMove: (String, Int) -> Unit): ReorderState<T> {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentSource by rememberUpdatedState(source)
    val currentOnMove by rememberUpdatedState(onMove)
    val state = remember(listState) {
        ReorderState(listState, scope, { currentSource }, keyOf) { key, index -> currentOnMove(key, index) }
    }
    LaunchedEffect(state) { state.scrollAtEdges() }
    return state
}

/** Rend un élément déplaçable, tout de suite (poignée) ou après un appui long (ligne entière). */
@Composable
fun Modifier.dragToReorder(state: ReorderState<*>, key: String, afterLongPress: Boolean): Modifier {
    val haptics = LocalHapticFeedback.current
    return pointerInput(state, key, afterLongPress) {
        val onStart: (Offset) -> Unit = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            state.start(key)
        }
        val onEnd = { state.drop(key) }
        val onDrag: (PointerInputChange, Offset) -> Unit = { change, amount ->
            change.consume()
            state.drag(key, amount.y)
        }
        if (afterLongPress) detectDragGesturesAfterLongPress(onStart, onEnd, onEnd, onDrag)
        else detectDragGestures(onStart, onEnd, onEnd, onDrag)
    }
}
