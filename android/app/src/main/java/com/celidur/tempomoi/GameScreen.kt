package com.celidur.tempomoi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uniffi.tempomoi_ffi.Game
import uniffi.tempomoi_ffi.GameSettings
import uniffi.tempomoi_ffi.Reward

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameScreen(state: UiState, model: AppViewModel, snackbar: SnackbarHostState) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var dressing by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar({
                Text(
                    stringResource(R.string.game),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            })
        },
        bottomBar = { TabBar(Tab.GAME, state.playing, model::show) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val game = state.game ?: return@Scaffold
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).readableWidth().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item("points") {
                val companion = game.companion
                if (companion != null) CompanionHeader(companion, game.points.toInt()) { dressing = true }
                else Text(
                    points(game.points.toInt()),
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (game.settings.boss) item("boss") { BossCard(game) }
            game.map?.let { map -> item("map") { MapCard(map, game.companion, model::advance) } }
            game.focus?.let { focus -> item("focus") { FocusCard(focus, model) } }
            if (game.studyToday || (game.settings.study && !game.defeated)) item("study") {
                StudyCard(game, model::startStudyDay)
            }
            if (game.settings.rewards) {
                item("rewards") {
                    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.game_rewards),
                            Modifier.weight(1f).semantics { heading() },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        IconButton({ adding = true }) {
                            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_reward))
                        }
                    }
                }
                if (state.rewards.isEmpty()) item("none") {
                    Text(stringResource(R.string.no_rewards), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(state.rewards, Reward::id) { reward ->
                    RewardRow(reward, game, Modifier.animateItem(), { editing = reward.id }) { model.buyReward(reward.id) }
                }
            }
        }
    }
    if (dressing) state.game?.let { game ->
        game.companion?.let { CompanionSheet(it, game.points, model) { dressing = false } }
    }
    if (adding) RewardSheet(null, model) { adding = false }
    state.rewards.find { it.id == editing }?.let { RewardSheet(it, model) { editing = null } }
}

@Composable
private fun StudyCard(game: Game, onStart: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val text = when {
        game.studyToday && game.defeated -> stringResource(R.string.study_done)
        game.studyToday -> pluralStringResource(R.plurals.study_left, game.left, game.left)
        game.settings.boss -> stringResource(R.string.study_text)
        else -> stringResource(R.string.study_plain_text)
    }
    Surface(
        Modifier.fillMaxWidth(),
        MaterialTheme.shapes.large,
        MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = if (game.studyToday) 12.dp else 4.dp)) {
            Text(stringResource(R.string.study_day), style = MaterialTheme.typography.titleMedium)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (!game.studyToday) FilledTonalButton({ confirming = true }) { Text(stringResource(R.string.study_start)) }
        }
    }
    if (confirming) AlertDialog(
        { confirming = false },
        confirmButton = {
            TextButton({ confirming = false; onStart() }) { Text(stringResource(R.string.study_start)) }
        },
        dismissButton = { CancelButton { confirming = false } },
        title = { Text(stringResource(R.string.study_day)) },
        text = { Text("$text ${stringResource(R.string.study_confirm)}") },
    )
}

@Composable
private fun RewardRow(reward: Reward, game: Game, modifier: Modifier, onEdit: () -> Unit, onBuy: () -> Unit) = Surface(
    onEdit,
    modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Row(
        Modifier.padding(start = 16.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(reward.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        val take = "${stringResource(R.string.take_reward, reward.name)}, ${points(reward.cost.toInt())}"
        FilledTonalButton(
            onBuy,
            Modifier.semantics { contentDescription = take },
            enabled = !game.rewardsLocked && game.points >= reward.cost,
        ) { Text(points(reward.cost.toInt())) }
    }
}

@Composable
private fun RewardSheet(reward: Reward?, model: AppViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(reward?.name.orEmpty()) }
    var cost by rememberSaveable { mutableStateOf(reward?.cost?.toString().orEmpty()) }
    val points = cost.toIntOrNull()?.takeIf { it in 1..9999 }
    FormSheet(stringResource(if (reward == null) R.string.new_reward else R.string.edit_reward), onDismiss) { close ->
        OutlinedTextField(
            name,
            { name = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.name)) },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            singleLine = true,
        )
        val wrong = cost.isNotEmpty() && points == null
        OutlinedTextField(
            cost,
            { cost = it.filter(Char::isDigit) },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.cost)) },
            supportingText = if (wrong) ({ Text(stringResource(R.string.cost_error)) }) else null,
            isError = wrong,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            singleLine = true,
        )
        SaveButton(name.isNotBlank() && points != null) {
            points?.let { model.saveReward(reward?.id, name, it) }
            close()
        }
        if (reward != null) TextButton({ model.deleteReward(reward.id); close() }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
fun GameSettingsForm(settings: GameSettings, onChange: (GameSettings) -> Unit) = Column {
    SwitchRow(R.string.game_mode, settings.enabled, R.string.game_mode_text) { onChange(settings.copy(enabled = it)) }
    if (!settings.enabled) return@Column
    StepperRow(R.string.game_goal, settings.goal, 1, 1..20) { onChange(settings.copy(goal = it)) }
    SwitchRow(R.string.game_boss, settings.boss) { onChange(settings.copy(boss = it)) }
    if (settings.boss) {
        SwitchRow(R.string.game_losses, settings.losses, R.string.game_losses_text) {
            onChange(settings.copy(losses = it))
        }
        SwitchRow(R.string.game_loot, settings.loot, R.string.game_loot_text) { onChange(settings.copy(loot = it)) }
    }
    SwitchRow(R.string.game_map, settings.map, R.string.game_map_text) { onChange(settings.copy(map = it)) }
    if (settings.map) {
        StepperRow(R.string.game_step_cost, settings.stepCost, 50, 50..500) { onChange(settings.copy(stepCost = it)) }
        SwitchRow(R.string.game_guardians, settings.guardians, R.string.game_guardians_text) {
            onChange(settings.copy(guardians = it))
        }
        if (settings.boss) SwitchRow(R.string.game_stronger, settings.stronger, R.string.game_stronger_text) {
            onChange(settings.copy(stronger = it))
        }
    }
    SwitchRow(R.string.game_focus, settings.focus) { onChange(settings.copy(focus = it)) }
    if (settings.focus) StepperRow(R.string.game_focus_minutes, settings.focusMinutes, 5, 5..60) {
        onChange(settings.copy(focusMinutes = it))
    }
    SwitchRow(R.string.game_rewards, settings.rewards) { onChange(settings.copy(rewards = it)) }
    SwitchRow(R.string.game_study, settings.study) { onChange(settings.copy(study = it)) }
    SwitchRow(R.string.game_companion, settings.companion) { onChange(settings.copy(companion = it)) }
}

@Composable
private fun StepperRow(label: Int, value: UInt, step: Int, range: IntRange, onChange: (UInt) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        val name = stringResource(label)
        Text(name, Modifier.weight(1f))
        for ((sign, action) in listOf("−" to R.string.less, "+" to R.string.more)) {
            val next = value.toInt() + if (sign == "+") step else -step
            val description = stringResource(action, name)
            if (sign == "+") Text(value.toString(), style = MaterialTheme.typography.titleMedium)
            TextButton(
                { onChange(next.toUInt()) },
                Modifier.semantics { contentDescription = description },
                enabled = next in range,
            ) { Text(sign, style = MaterialTheme.typography.titleLarge) }
        }
    }

@Composable
fun SwitchRow(label: Int, checked: Boolean, text: Int? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(label))
        if (text != null) Text(
            stringResource(text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Switch(checked, null)
}
