package com.celidur.tempomoi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import uniffi.tempomoi_ffi.Item
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.ListSummary

private val sentences = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next)

/** Crée une liste quand `list` est `null`, sinon la modifie. */
@Composable
fun ListSheet(list: ListSummary?, state: UiState, model: AppViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(list?.name.orEmpty()) }
    var kind by rememberSaveable { mutableStateOf(list?.kind ?: ListKind.SIMPLE) }
    // Tant que rien n'est choisi, la couleur et l'icône suivent le type.
    var pickedColor by rememberSaveable { mutableStateOf(list?.color) }
    var pickedIcon by rememberSaveable { mutableStateOf(list?.icon) }
    val wasInGame = list != null && list.id in state.inGame
    var inGame by rememberSaveable { mutableStateOf(wasInGame) }
    val color = pickedColor ?: kind.style.color
    val icon = pickedIcon ?: kind.style.icon

    FormSheet(stringResource(if (list == null) R.string.new_list else R.string.edit_list), onDismiss) { close ->
        val save = {
            if (name.isNotBlank()) {
                if (list == null) model.createList(name, kind, color, icon)
                else model.updateList(list.id, name, color, icon, inGame.takeIf { it != wasInGame })
                close()
            }
        }
        val focus = remember { FocusRequester() }
        if (list == null) LaunchedEffect(focus) { focus.requestFocus() }
        OutlinedTextField(
            name,
            { name = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(stringResource(R.string.name)) },
            keyboardOptions = sentences.copy(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { save() },
            singleLine = true,
        )
        if (list == null) Choices(R.string.kind, 8) {
            ListKind.entries.forEach {
                FilterChip(it == kind, { kind = it }, { Text(stringResource(it.style.label)) })
            }
        }
        ColorChoices(color) { pickedColor = it }
        Choices(R.string.icon, perRow = 4) {
            listIcons.forEach { (key, option) ->
                val selected = key == icon
                Swatch(selected, stringResource(option.label), { pickedIcon = key }) {
                    val fill = if (selected) accent(color).copy(alpha = 0.14f) else Color.Transparent
                    Box(Modifier.size(40.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(option.drawable),
                            null,
                            tint = if (selected) accent(color) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (state.playing && list != null && list.kind != ListKind.TEMPLATE) {
            if (list.kind == ListKind.ROUTINE) SwitchRow(R.string.routine_in_game, inGame) { inGame = it }
            else SwitchRow(R.string.list_in_game, inGame, R.string.list_in_game_text) { inGame = it }
        }
        SaveButton(name.isNotBlank(), onClick = save)
    }
}

@Composable
fun CopySheet(template: ListSummary, model: AppViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(template.name) }
    FormSheet(stringResource(R.string.use_template), onDismiss) { close ->
        val create = {
            if (name.isNotBlank()) {
                model.copyList(template.id, name)
                close()
            }
        }
        OutlinedTextField(
            name,
            { name = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.name)) },
            keyboardOptions = sentences.copy(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { create() },
            singleLine = true,
        )
        SaveButton(name.isNotBlank(), R.string.create_copy, create)
    }
}

@Composable
fun ItemSheet(
    item: Item,
    due: Due?,
    canRemind: Boolean,
    model: AppViewModel,
    onReminder: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(item.text) }
    var quantity by rememberSaveable { mutableStateOf(item.quantity.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(item.note.orEmpty()) }

    FormSheet(stringResource(R.string.edit_item), onDismiss) { close ->
        OutlinedTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.text)) },
            keyboardOptions = sentences,
        )
        OutlinedTextField(
            quantity,
            { quantity = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.quantity)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            singleLine = true,
        )
        OutlinedTextField(
            note,
            { note = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.note)) },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            minLines = 2,
        )
        if (canRemind) OutlinedButton(onReminder, Modifier.fillMaxWidth()) {
            Icon(painterResource(due?.icon ?: R.drawable.ic_bell), null, Modifier.size(18.dp))
            Text(
                due?.let { dueText(it) } ?: stringResource(R.string.add_reminder),
                Modifier.padding(start = 8.dp),
            )
        }
        SaveButton(text.isNotBlank()) {
            model.updateItem(item.id, text, quantity, note)
            close()
        }
    }
}

@Composable
fun Choices(label: Int, spacing: Int = 0, perRow: Int = Int.MAX_VALUE, content: @Composable () -> Unit) {
    Column {
        Text(
            stringResource(label),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(spacing.dp), maxItemsInEachRow = perRow) { content() }
    }
}

@Composable
fun ColorChoices(selected: String, onPick: (String) -> Unit) = Choices(R.string.color) {
        listColors.forEach { (key, option) ->
            Swatch(key == selected, stringResource(option.label), { onPick(key) }) {
                Box(Modifier.size(32.dp).background(accent(key), CircleShape), contentAlignment = Alignment.Center) {
                    if (key == selected) Icon(
                        painterResource(R.drawable.ic_check),
                        null,
                        Modifier.size(20.dp),
                        MaterialTheme.colorScheme.background,
                    )
                }
            }
        }
    }

@Composable
private fun Swatch(selected: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun SaveButton(enabled: Boolean, label: Int = R.string.save, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth(), enabled) { Text(stringResource(label)) }
