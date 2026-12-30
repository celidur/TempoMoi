package com.celidur.tempomoi

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.ListSummary

private const val NEW_LIST = ""

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(lists: List<ListSummary>, state: UiState, model: AppViewModel, snackbar: SnackbarHostState) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var reminding by rememberSaveable { mutableStateOf<ReminderTarget?>(null) }
    val reorder = rememberReorderState(lists, ListSummary::id, model::moveList)

    Scaffold(
        topBar = {
            TopAppBar({
                Text(
                    stringResource(R.string.lists),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            })
        },
        floatingActionButton = {
            if (lists.isNotEmpty()) FloatingActionButton(
                { editing = NEW_LIST },
                containerColor = MaterialTheme.colorScheme.primary,
            ) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_list)) }
        },
        bottomBar = { TabBar(Tab.LISTS, state.playing, model::show) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (lists.isEmpty()) EmptyState(
            R.drawable.ic_list,
            stringResource(R.string.no_lists_title),
            stringResource(R.string.no_lists_text),
            Modifier.padding(padding),
        ) {
            Button({ editing = NEW_LIST }) { Text(stringResource(R.string.create_list)) }
        } else LazyColumn(
            Modifier.fillMaxSize().readableWidth(),
            reorder.listState,
            contentPadding = padding.withListMargins(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(reorder.items, { _, list -> list.id }) { index, list ->
                val dragged = reorder.isDragged(list.id)
                ListRow(
                    list,
                    state.due[list.id],
                    lifted = dragged,
                    onEdit = { editing = list.id },
                    onReminder = { reminding = ReminderTarget(list.id, null, list.name) },
                    onDelete = { model.deleteList(list.id) },
                    modifier = Modifier
                        .then(if (dragged) Modifier.zIndex(1f) else Modifier.animateItem())
                        .graphicsLayer { translationY = reorder.translation(list.id) },
                    contentModifier = Modifier
                        .clickable { model.open(list.id) }
                        .dragToReorder(reorder, list.id, afterLongPress = true),
                    actions = moveActions(index, lists.size) { model.moveList(list.id, it) },
                )
            }
        }
    }

    editing?.let { id ->
        val list = lists.find { it.id == id }
        if (list != null || id == NEW_LIST) ListSheet(list, state, model) { editing = null }
    }
    reminding?.let { ReminderSheet(it, state.access, model) { reminding = null } }
}

@Composable
private fun PaddingValues.withListMargins(): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction) + 16.dp,
        top = calculateTopPadding() + 8.dp,
        end = calculateEndPadding(direction) + 16.dp,
        // Laisse la dernière liste visible au-dessus du bouton d'ajout.
        bottom = calculateBottomPadding() + 88.dp,
    )
}

@Composable
private fun ListRow(
    list: ListSummary,
    due: Due?,
    lifted: Boolean,
    onEdit: () -> Unit,
    onReminder: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
    contentModifier: Modifier,
    actions: List<CustomAccessibilityAction>,
) {
    val elevation by animateDpAsState(if (lifted) 6.dp else 0.dp, label = "elevation")
    Surface(
        modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = elevation,
    ) {
        Row(
            contentModifier.semantics { customActions = actions }.padding(start = 12.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = accent(list.color)
            Box(
                Modifier.size(44.dp).background(color.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(iconFor(list.icon)), null, tint = color) }
            Column(Modifier.weight(1f)) {
                Text(list.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    progressText(list),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                due?.let { DueLabel(it) }
            }
            ListMenu(stringResource(R.string.list_options, list.name), onEdit, onReminder, onDelete)
        }
    }
}

@Composable
fun progressText(list: ListSummary): String = when {
    list.total == 0u -> stringResource(R.string.empty)
    list.kind == ListKind.TEMPLATE -> pluralStringResource(R.plurals.template_items, list.total.toInt(), list.total.toInt())
    else -> stringResource(R.string.progress, list.done.toInt(), list.total.toInt())
}
