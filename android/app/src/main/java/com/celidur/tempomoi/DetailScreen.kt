package com.celidur.tempomoi

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import uniffi.tempomoi_ffi.Item
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.ListSummary

/** `items` vaut `null` pendant la première lecture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(list: ListSummary?, items: List<Item>?, state: UiState, model: AppViewModel, snackbar: SnackbarHostState) {
    if (list == null) return
    var editingList by rememberSaveable { mutableStateOf(false) }
    var editingItem by rememberSaveable { mutableStateOf<String?>(null) }
    var reminding by rememberSaveable { mutableStateOf<ReminderTarget?>(null) }
    val (done, open) = remember(items) { items.orEmpty().partition(Item::checked) }
    val reorder = rememberReorderState(open, Item::id, model::moveItem)
    val color = accent(list.color)
    val template = list.kind == ListKind.TEMPLATE
    var copying by rememberSaveable { mutableStateOf(false) }

    // Montre l'élément qui vient d'être ajouté.
    var added by remember { mutableStateOf(false) }
    LaunchedEffect(open.lastOrNull()?.id) {
        if (added && open.isNotEmpty()) reorder.listState.animateScrollToItem(open.lastIndex)
        added = false
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                list.name,
                                Modifier.semantics { heading() },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    progressText(list),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                state.due[list.id]?.let { DueLabel(it) }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(model::close) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                    },
                    actions = {
                        ListMenu(
                            stringResource(R.string.options),
                            onEdit = { editingList = true },
                            onReminder = { reminding = ReminderTarget(list.id, null, list.name) },
                            onDelete = { model.deleteList(list.id) },
                        )
                    },
                )
                state.game?.takeIf { state.playing && it.settings.boss && !template && list.id in state.inGame }?.let {
                    BossCard(it, Modifier.readableWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp), compact = true)
                }
                if (template && !items.isNullOrEmpty()) Button(
                    { copying = true },
                    Modifier.readableWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                ) { Text(stringResource(R.string.use_template)) }
            }
        },
        bottomBar = {
            AddBar(color) { text, onFailure ->
                added = true
                model.addItem(list.id, text, onFailure)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (items?.isEmpty() == true) EmptyState(
            iconFor(list.icon),
            stringResource(R.string.no_items_title),
            stringResource(R.string.no_items_text),
            Modifier.padding(padding),
        ) else LazyColumn(Modifier.fillMaxSize().readableWidth(), reorder.listState, contentPadding = padding) {
            itemsIndexed(reorder.items, { _, item -> item.id }) { index, item ->
                val dragged = reorder.isDragged(item.id)
                ItemRow(
                    item,
                    state.due[item.id],
                    color,
                    template,
                    lifted = dragged,
                    onEdit = { editingItem = item.id },
                    model = model,
                    modifier = Modifier
                        .then(if (dragged) Modifier.zIndex(1f) else Modifier.animateItem())
                        .graphicsLayer { translationY = reorder.translation(item.id) },
                    handle = Modifier.dragToReorder(reorder, item.id, afterLongPress = false),
                    actions = moveActions(index, open.size) { model.moveItem(item.id, it) },
                )
            }
            if (open.isNotEmpty() && !template) item("hint") {
                Text(
                    stringResource(R.string.long_press_hint),
                    // TalkBack annonce déjà le geste sur chaque ligne.
                    Modifier.animateItem().padding(horizontal = 16.dp, vertical = 8.dp).clearAndSetSemantics {},
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Un modèle n'a pas de cases, même si le cœur en garde d'anciennes.
            if (done.isNotEmpty() && !template) item("done") {
                Row(
                    Modifier.animateItem().padding(start = 16.dp, top = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.done_items),
                        Modifier.weight(1f).semantics { heading() },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    TextButton({ model.clearChecked(list.id) }) { Text(stringResource(R.string.clear)) }
                }
            }
            items(done, Item::id) { item ->
                ItemRow(
                    item,
                    // Dans une routine, un élément coché sonnera de nouveau après la remise à zéro.
                    state.due[item.id],
                    color,
                    template,
                    onEdit = { editingItem = item.id },
                    model = model,
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }

    if (copying) CopySheet(list, model) { copying = false }
    if (editingList) ListSheet(list, state, model) { editingList = false }
    items?.find { it.id == editingItem }?.let { item ->
        ItemSheet(
            item,
            state.due[item.id],
            canRemind = !item.checked || list.kind == ListKind.ROUTINE,
            model = model,
            onReminder = { reminding = ReminderTarget(list.id, item.id, item.text) },
        ) { editingItem = null }
    }
    reminding?.let { ReminderSheet(it, state.access, model) { reminding = null } }
}

@Composable
private fun ItemRow(
    item: Item,
    due: Due?,
    color: Color,
    template: Boolean,
    onEdit: () -> Unit,
    model: AppViewModel,
    modifier: Modifier,
    lifted: Boolean = false,
    handle: Modifier? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val elevation by animateDpAsState(if (lifted) 6.dp else 0.dp, label = "elevation")
    val delete = CustomAccessibilityAction(stringResource(R.string.delete)) { model.deleteItem(item.id); true }
    // Pas de rememberSaveable : un élément restauré reviendrait dans l'état « glissé ».
    val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled) { it * 0.4f } }

    SwipeToDismissBox(
        swipe,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(painterResource(R.drawable.ic_delete), null, tint = MaterialTheme.colorScheme.onError) }
        },
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        onDismiss = { model.deleteItem(item.id) },
    ) {
        Surface(color = MaterialTheme.colorScheme.background, shadowElevation = elevation) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val edit = stringResource(R.string.edit)
                val toggle = stringResource(if (item.checked) R.string.uncheck else R.string.check)
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .then(
                            if (template) Modifier.clickable(onClickLabel = edit, onClick = onEdit)
                            else Modifier
                                .combinedClickable(
                                    onClickLabel = toggle,
                                    role = Role.Checkbox,
                                    onLongClickLabel = edit,
                                    onLongClick = onEdit,
                                    onClick = { model.setChecked(item.id, !item.checked) },
                                )
                                .semantics { toggleableState = ToggleableState(item.checked) },
                        )
                        .semantics { customActions = actions + delete }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val checked = item.checked && !template
                    Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
                        if (template) Box(Modifier.size(8.dp).background(color, CircleShape))
                        else Checkbox(
                            item.checked,
                            // Toute la ligne coche.
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = color,
                                checkmarkColor = MaterialTheme.colorScheme.background,
                            ),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.text,
                            color = if (checked) muted else MaterialTheme.colorScheme.onBackground,
                            textDecoration = if (checked) TextDecoration.LineThrough else null,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        item.note?.let {
                            Text(
                                it,
                                color = muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        due?.let { DueLabel(it) }
                    }
                    item.quantity?.let { Text(it, color = muted, style = MaterialTheme.typography.bodyMedium) }
                }
                // TalkBack passe par les actions « Monter » et « Descendre ».
                handle?.let {
                    Box(it.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_drag), null, tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun AddBar(color: Color, onAdd: (text: String, onFailure: () -> Unit) -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    val add = {
        val text = draft
        if (text.isNotBlank()) {
            draft = ""
            onAdd(text) { if (draft.isEmpty()) draft = text }
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).union(WindowInsets.displayCutout))
                .readableWidth()
                .padding(start = 16.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val clear = Color.Transparent
            TextField(
                draft,
                { draft = it },
                Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.add_item)) },
                // Sans action par défaut, le clavier reste ouvert pour l'élément suivant.
                keyboardActions = KeyboardActions { add() },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    cursorColor = color,
                    focusedIndicatorColor = clear,
                    unfocusedIndicatorColor = clear,
                ),
            )
            FilledIconButton(
                add,
                Modifier.size(48.dp),
                enabled = draft.isNotBlank(),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = color,
                    contentColor = MaterialTheme.colorScheme.background,
                ),
            ) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add)) }
        }
    }
}
