package com.celidur.tempomoi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import uniffi.tempomoi_ffi.Alert
import uniffi.tempomoi_ffi.ListSummary
import uniffi.tempomoi_ffi.Theme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(state: UiState, model: AppViewModel, snackbar: SnackbarHostState) {
    var settings by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                {
                    Text(
                        stringResource(R.string.today_title),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    IconButton({ settings = true }) {
                        Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                    }
                },
            )
        },
        bottomBar = { TabBar(Tab.TODAY, state.playing, model::show) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val today = state.today ?: return@Scaffold
        val game = state.game?.takeIf { state.playing && (it.settings.boss || it.bite != null) }
        val scroll = rememberLazyListState()
        // Une carte ajoutée en haut resterait cachée au-dessus de l'écran.
        val cards = listOf(game?.bite != null, game?.settings?.boss == true).count { it }
        LaunchedEffect(cards) { if (scroll.firstVisibleItemIndex in 1..cards) scroll.scrollToItem(0) }
        if (game == null && today.late.isEmpty() && today.routines.isEmpty() && today.upcoming.isEmpty()) EmptyState(
            R.drawable.ic_today,
            stringResource(R.string.nothing_today_title),
            stringResource(R.string.nothing_today_text),
            Modifier.padding(padding),
        ) {
            Button({ model.show(Tab.LISTS) }) { Text(stringResource(R.string.see_lists)) }
        } else LazyColumn(
            Modifier.fillMaxSize().padding(padding).readableWidth().padding(horizontal = 16.dp),
            scroll,
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            game?.bite?.let { bite -> item("bite") { BiteCard(bite, Modifier.animateItem(), model::dismissBite) } }
            if (game?.settings?.boss == true) item("boss") {
                BossCard(game, Modifier.animateItem().padding(top = 4.dp)) { model.show(Tab.GAME) }
            }
            section(R.string.late, today.late, { "late-${it.reminderId}" }) { alert, modifier ->
                LateRow(alert, model, modifier)
            }
            section(R.string.routines, today.routines, ListSummary::id) { list, modifier ->
                RoutineRow(list, modifier) { model.open(list.id) }
            }
            section(R.string.later_today, today.upcoming, { "${it.reminderId}/${it.occurrence}" }) { alert, modifier ->
                UpcomingRow(alert, modifier) { model.open(alert.listId) }
            }
        }
    }
    if (settings) SettingsSheet(state, model) { settings = false }
}

private fun <T> LazyListScope.section(
    title: Int,
    rows: List<T>,
    key: (T) -> String,
    row: @Composable (T, Modifier) -> Unit,
) {
    if (rows.isEmpty()) return
    item("title-$title") {
        Text(
            stringResource(title),
            Modifier.animateItem().padding(top = 12.dp).semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleSmall,
        )
    }
    items(rows, key) { row(it, Modifier.animateItem()) }
}

@Composable
private fun Card(modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) = Surface(
    onClick,
    modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainer,
    content = content,
)

/** Texte de l'élément puis sa liste, ou seulement la liste quand le rappel la vise. */
@Composable
private fun AlertTitle(alert: Alert, modifier: Modifier = Modifier) = Column(modifier) {
    Text(alert.itemText ?: alert.listName, style = MaterialTheme.typography.titleMedium)
    if (alert.itemText != null) Text(
        alert.listName,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun LateRow(alert: Alert, model: AppViewModel, modifier: Modifier) =
    Card(modifier, { model.open(alert.listId) }) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp)) {
            AlertTitle(alert)
            Text(
                dueText(Due(alert.atMillis, alert.alarm)),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ model.complete(alert) }) { Text(stringResource(R.string.alert_done)) }
                TextButton({ model.snooze(alert) }) { Text(stringResource(R.string.alert_later)) }
            }
        }
    }

@Composable
private fun RoutineRow(list: ListSummary, modifier: Modifier, onClick: () -> Unit) = Card(modifier, onClick) {
    val done = list.total > 0u && list.done == list.total
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val color = if (done) muted else accent(list.color)
    Row(
        Modifier.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).background(color.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(iconFor(list.icon)), null, tint = color) }
        Column(Modifier.weight(1f)) {
            Text(
                list.name,
                color = if (done) muted else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(progressText(list), color = muted, style = MaterialTheme.typography.bodyMedium)
        }
        if (done) Icon(painterResource(R.drawable.ic_check), stringResource(R.string.routine_done), tint = muted)
    }
}

@Composable
private fun UpcomingRow(alert: Alert, modifier: Modifier, onClick: () -> Unit) = Card(modifier, onClick) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            timeText(Instant.ofEpochMilli(alert.atMillis)),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium,
        )
        AlertTitle(alert, Modifier.weight(1f))
    }
}

private val Theme.label
    get() = when (this) {
        Theme.SYSTEM -> R.string.theme_system
        Theme.LIGHT -> R.string.theme_light
        Theme.DARK -> R.string.theme_dark
    }

@Composable
private fun SettingsSheet(state: UiState, model: AppViewModel, onDismiss: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val time = LocalTime.MIDNIGHT.plusMinutes(state.dayStart.toLong())
    FormSheet(stringResource(R.string.settings), onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Le jour ne compte pas : seule l'heure est affichée.
            val sample = time.atDate(LocalDate.of(2027, 1, 1)).atZone(ZoneId.systemDefault()).toInstant()
            PickerButton(R.string.day_start, timeText(sample)) { picking = true }
            Text(
                stringResource(R.string.day_start_text),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Choices(R.string.theme, 8) {
            Theme.entries.forEach {
                FilterChip(it == state.theme, { model.setTheme(it) }, { Text(stringResource(it.label)) })
            }
        }
        state.game?.settings?.let { GameSettingsForm(it, model::setGameSettings) }
        BackupSection(state.backingUp, model)
    }
    if (picking) TimeDialog(time, { picking = false }) { model.setDayStart(it.hour * 60 + it.minute) }
}
