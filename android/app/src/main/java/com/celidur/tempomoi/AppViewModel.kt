package com.celidur.tempomoi

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.tempomoi_ffi.Alert
import uniffi.tempomoi_ffi.Game
import uniffi.tempomoi_ffi.GameSettings
import uniffi.tempomoi_ffi.Item
import uniffi.tempomoi_ffi.ListDetail
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.ListSummary
import uniffi.tempomoi_ffi.Repeat
import uniffi.tempomoi_ffi.Reward
import uniffi.tempomoi_ffi.Store
import uniffi.tempomoi_ffi.StoreException
import uniffi.tempomoi_ffi.Theme
import uniffi.tempomoi_ffi.Today

data class UiState(
    /** `null` tant que la première lecture n'est pas finie. */
    val lists: List<ListSummary>? = null,
    val openId: String? = null,
    val detail: ListDetail? = null,
    val message: Message? = null,
    val loadFailed: Boolean = false,
    /** Prochaine échéance des rappels, par identifiant de liste ou d'élément. */
    val due: Map<String, Due> = emptyMap(),
    val access: AlertAccess = AlertAccess(notifications = true, exact = true, alarms = true),
    val permissionStep: PermissionStep? = null,
    val tab: Tab = Tab.TODAY,
    val today: Today? = null,
    /** Minutes après minuit. */
    val dayStart: Int = 0,
    /** Instant où la journée suivante commence. */
    val nextDay: Long = Long.MAX_VALUE,
    val game: Game? = null,
    val rewards: List<Reward> = emptyList(),
    /** Listes qui comptent en entier dans le jeu. */
    val inGame: Set<String> = emptySet(),
    val theme: Theme = Theme.SYSTEM,
    /** Un fichier est en cours d'écriture ou de lecture. */
    val backingUp: Boolean = false,
    val backupResult: BackupResult? = null,
) {
    val playing get() = game?.settings?.enabled == true
}

enum class Tab(val label: Int, val icon: Int) {
    TODAY(R.string.today_title, R.drawable.ic_today),
    LISTS(R.string.lists, R.drawable.ic_list),
    GAME(R.string.game, R.drawable.ic_game),
}

/** `text` est un pluriel quand `count` est donné. */
class Message(
    val text: Int,
    val count: Int? = null,
    val settings: SettingsPage? = null,
    val undo: (Store.() -> Unit)? = null,
)

class AppViewModel(
    private val storage: Storage,
    private val reminders: Reminders,
    private val appearance: Appearance,
    private val backups: BackupFiles,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(UiState(openId = saved[OPEN_ID], tab = saved[TAB] ?: Tab.TODAY))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pendingWrites = 0

    /** Le dernier rappel enregistré est une alarme : la demande d'autorisation le dit. */
    private var savedAlarm = false

    /** La demande d'autorisation en cours vient d'une séance de concentration, pas d'un rappel. */
    private var askedForFocus = false

    init {
        viewModelScope.launch { reminders.changes.collect { read() } }
    }

    /**
     * Relit tout à chaque retour dans l'app, car l'heure, le jour ou une autorisation ont pu changer,
     * puis au début de chaque journée tant que l'app reste visible.
     */
    suspend fun whileVisible() {
        while (true) {
            read()
            storage.run { reminders.refresh(this) }
            // Par petites attentes : l'heure du téléphone ou celle du réglage peut changer entre-temps.
            do {
                delay((_state.value.nextDay - reminders.clock()).coerceIn(1_000, 60_000))
            } while (reminders.clock() < _state.value.nextDay)
        }
    }

    fun show(tab: Tab) {
        saved[TAB] = tab
        _state.update { it.copy(tab = tab) }
    }

    fun reload() {
        viewModelScope.launch { read() }
    }

    fun open(id: String) {
        saved[OPEN_ID] = id
        _state.update { it.copy(openId = id, detail = it.detail?.takeIf { detail -> detail.list.id == id }) }
        reload()
    }

    fun close() {
        saved[OPEN_ID] = null
        // `detail` reste en place : l'écran s'en sert pendant l'animation de sortie.
        _state.update { it.copy(openId = null) }
    }

    fun createList(name: String, kind: ListKind, color: String, icon: String) =
        write(onDone = { open(it.id) }) { createList(name, kind, color, icon) }

    fun copyList(id: String, name: String) = write(onDone = { open(it.id) }) { copyList(id, name) }

    /** `inGame` vaut `null` pour ne pas y toucher. */
    fun updateList(id: String, name: String, color: String, icon: String, inGame: Boolean?) =
        write {
            updateList(id, name, color, icon)
            inGame?.let { setListInGame(id, it) }
        }

    fun deleteList(id: String) {
        if (_state.value.openId == id) close()
        write(
            optimistic = { it.copy(lists = it.lists?.filter { list -> list.id != id }) },
            onDone = { show(Message(R.string.list_deleted) { restoreList(id) }) },
        ) { deleteList(id) }
    }

    fun moveList(id: String, toIndex: Int) =
        write(optimistic = { it.copy(lists = it.lists?.moved(toIndex) { list -> list.id == id }) }) {
            moveList(id, toIndex.toUInt())
        }

    fun addItem(listId: String, text: String, onFailure: () -> Unit) =
        write(onFailure = onFailure) { addItem(listId, text, null) }

    fun updateItem(id: String, text: String, quantity: String, note: String) =
        write { updateItem(id, text, quantity, note) }

    fun setChecked(id: String, checked: Boolean) =
        write(
            optimistic = {
                it.withItems { items -> items.map { item -> if (item.id == id) item.copy(checked = checked) else item } }
            },
        ) { setChecked(id, checked) }

    fun deleteItem(id: String) =
        write(
            optimistic = { it.withItems { items -> items.filter { item -> item.id != id } } },
            onDone = { show(Message(R.string.item_deleted) { restoreItem(id) }) },
        ) { deleteItem(id) }

    fun clearChecked(listId: String) =
        write(
            optimistic = { it.withItems { items -> items.filterNot(Item::checked) } },
            onDone = { ids -> show(Message(R.plurals.items_cleared, ids.size) { ids.forEach(::restoreItem) }) },
        ) { clearChecked(listId) }

    /** `toIndex` compte seulement les éléments à faire. */
    fun moveItem(id: String, toIndex: Int) =
        write(
            optimistic = {
                it.withItems { items ->
                    val (done, open) = items.partition(Item::checked)
                    open.moved(toIndex) { item -> item.id == id } + done
                }
            },
        ) { moveItem(id, toIndex.toUInt()) }

    suspend fun reminderForm(target: ReminderTarget): ReminderForm =
        attempt { storage.run { reminder(target.listId, target.itemId) } }
            .onFailure { show(Message(it.messageId())) }
            .getOrNull()?.let(ReminderForm::of) ?: ReminderForm.new()

    fun setReminder(target: ReminderTarget, start: LocalDateTime, repeat: Repeat, alarm: Boolean = false) =
        write(
            onDone = {
                savedAlarm = alarm
                _state.update { it.copy(permissionStep = PermissionStep.NOTIFICATIONS) }
            },
        ) {
            val replaced = reminder(target.listId, target.itemId)
            setReminder(target.listId, target.itemId, start.toString(), repeat, alarm)
            replaced?.let { reminders.dismiss(it.id) }
        }

    fun removeReminder(id: String) =
        write {
            removeReminder(id)
            reminders.dismiss(id)
        }

    fun complete(alert: Alert) =
        write(optimistic = { it.withoutLate(alert) }) {
            completeOccurrence(alert.reminderId, alert.occurrence)
            reminders.dismiss(alert.reminderId, alert.occurrence)
        }

    fun snooze(alert: Alert) =
        write(optimistic = { it.withoutLate(alert) }) {
            snoozeOccurrence(alert.reminderId, alert.occurrence, reminders.snoozeEnd())
            reminders.dismiss(alert.reminderId, alert.occurrence)
        }

    fun setDayStart(minutes: Int) =
        write(optimistic = { it.copy(dayStart = minutes) }) { setDayStart(minutes.toUInt()) }

    fun setTheme(theme: Theme) {
        appearance.apply(theme)
        write(optimistic = { it.copy(theme = theme) }) { setTheme(theme) }
    }

    fun exportTo(uri: Uri) = backUp {
        backups.write(uri, storage.run { exportBackup() })
        BackupResult.Exported
    }

    fun importFrom(uri: Uri) = backUp {
        val text = backups.read(uri)
        storage.run {
            val summary = reminders.import(this, text)
            savedAlarm = reminders.hasAlarm(this)
            BackupResult.Imported(summary)
        }
    }

    private fun backUp(action: suspend () -> BackupResult) {
        _state.update { it.copy(backingUp = true) }
        viewModelScope.launch {
            val result = attempt { action() }.getOrElse {
                Log.w("Backup", "Sauvegarde refusée", it)
                BackupResult.Failed(it.messageId())
            }
            read()
            _state.update { it.copy(backingUp = false, backupResult = result) }
        }
    }

    fun show(result: BackupResult) = _state.update { it.copy(backupResult = result) }

    /** Après le résultat d'un import, demande les autorisations comme pour un rappel saisi à la main. */
    fun endBackup() = _state.update {
        val reminders = (it.backupResult as? BackupResult.Imported)?.summary?.reminders ?: 0u
        it.copy(
            backupResult = null,
            permissionStep = if (reminders > 0u) PermissionStep.NOTIFICATIONS else it.permissionStep,
        )
    }

    fun setGameSettings(settings: GameSettings) =
        write(optimistic = { it.copy(game = it.game?.copy(settings = settings)) }) {
            setGameSettings(settings, reminders.zone, reminders.clock())
        }

    fun startStudyDay() = write { startStudyDay(reminders.zone, reminders.clock()) }

    fun dismissBite() = write(optimistic = { it.copy(game = it.game?.copy(bite = null)) }) { dismissBite() }

    /** Ajoute une récompense quand `id` est `null`. */
    fun saveReward(id: String?, name: String, cost: Int) =
        write { if (id == null) addReward(name, cost.toUInt()) else updateReward(id, name, cost.toUInt()) }

    fun deleteReward(id: String) =
        write(onDone = { show(Message(R.string.reward_deleted) { restoreReward(id) }) }) { deleteReward(id) }

    fun buyReward(id: String) =
        write(onDone = { purchase -> show(Message(R.string.reward_bought) { cancelPurchase(purchase) }) }) {
            buyReward(id, reminders.zone, reminders.clock())
        }

    fun now(): Long = reminders.clock()

    fun advance() = write(onDone = { show(Message(R.string.map_advanced) { undoAdvance() }) }) {
        advance(reminders.zone, reminders.clock())
    }

    fun startFocus() = write(
        onDone = {
            askedForFocus = true
            _state.update { it.copy(permissionStep = PermissionStep.NOTIFICATIONS) }
        },
    ) { reminders.scheduleFocusEnd(startFocus(reminders.zone, reminders.clock())) }

    fun cancelFocus() = write {
        cancelFocus()
        reminders.scheduleFocusEnd(null)
    }

    fun setCompanion(name: String, color: String) = write { setCompanion(name, color) }

    fun buyGear(id: String) = write { buyGear(id, reminders.zone, reminders.clock()) }

    fun returnGear(id: String) = write { returnGear(id) }

    fun wearGear(id: String, worn: Boolean) = write { wearGear(id, worn) }

    fun endPermissionStep() = _state.update { it.copy(permissionStep = null) }

    fun onNotificationsAnswered() {
        reload()
        if (askedForFocus) {
            askedForFocus = false
            if (!reminders.notificationsAllowed) {
                show(Message(R.string.focus_silent, settings = SettingsPage.NOTIFICATIONS))
            }
            return
        }
        if (!reminders.notificationsAllowed) {
            show(Message(R.string.reminder_saved_silent, settings = SettingsPage.NOTIFICATIONS))
        } else if (savedAlarm && !reminders.exactAllowed && !reminders.alarmAsked) {
            reminders.alarmAsked = true
            _state.update { it.copy(permissionStep = PermissionStep.ALARMS) }
        } else if (!savedAlarm && !reminders.exactAllowed && !reminders.exactAsked) {
            reminders.exactAsked = true
            _state.update { it.copy(permissionStep = PermissionStep.EXACT_ALARMS) }
        }
    }

    fun undo(message: Message) {
        dismiss(message)
        message.undo?.let { write(block = it) }
    }

    fun dismiss(message: Message) = _state.update { if (it.message === message) it.copy(message = null) else it }

    private fun show(message: Message) = _state.update { it.copy(message = message) }

    /** Montre tout de suite le résultat attendu, enregistre, puis relit la base. */
    private fun <T> write(
        optimistic: (UiState) -> UiState = { it },
        onDone: (T) -> Unit = {},
        onFailure: () -> Unit = {},
        block: Store.() -> T,
    ) {
        _state.update(optimistic)
        pendingWrites++
        viewModelScope.launch {
            val result = attempt {
                storage.run {
                    // Avant aussi : un rappel créé à l'instant ne doit pas sonner pour une heure déjà passée.
                    reminders.catchUp(this)
                    block().also { reminders.refresh(this) }
                }
            }
            pendingWrites--
            result.onSuccess(onDone).onFailure {
                show(Message(it.messageId()))
                onFailure()
            }
            read()
        }
    }

    private suspend fun read() {
        val openId = _state.value.openId
        val result = attempt {
            storage.run {
                reminders.catchUp(this)
                val detail = try {
                    openId?.let(::list)
                } catch (_: StoreException.NotFound) {
                    null
                }
                val lists = lists()
                val dayStart = dayStart().toInt()
                Snapshot(
                    lists,
                    detail,
                    reminders.nextDue(this, lists),
                    reminders.today(this),
                    dayStart,
                    reminders.game(this),
                    rewards(),
                    lists.map(ListSummary::id).filter(::listInGame).toSet(),
                    theme(),
                    AlertAccess(reminders.notificationsAllowed, reminders.exactAllowed, reminders.alarmsAllowed),
                )
            }
        }
        // Une lecture plus ancienne qu'une modification en cours annulerait son affichage.
        if (pendingWrites > 0) return
        result.onSuccess { (lists, detail, due, today, dayStart, game, rewards, inGame, theme, access) ->
            appearance.apply(theme)
            if (openId != null && detail == null && _state.value.openId == openId) close()
            _state.update {
                val current = detail != null && it.openId == openId
                it.copy(
                    lists = lists,
                    detail = if (current) detail else it.detail,
                    loadFailed = false,
                    due = due,
                    today = today,
                    dayStart = dayStart,
                    game = game,
                    rewards = rewards,
                    inGame = inGame,
                    nextDay = nextDay(reminders.clock(), dayStart),
                    theme = theme,
                    access = access,
                )
            }
        }.onFailure {
            if (_state.value.lists == null) _state.update { it.copy(loadFailed = true) }
            else show(Message(it.messageId()))
        }
    }

    companion object {
        private const val OPEN_ID = "openId"
        private const val TAB = "tab"

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TempoMoiApp
                AppViewModel(app.storage, app.reminders, app.appearance, app.backups, createSavedStateHandle())
            }
        }
    }
}

private inline fun <T> attempt(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException || it is Error) throw it }

private fun Throwable.messageId() = when (this) {
    is StoreException.InvalidBackup -> R.string.error_invalid_backup
    is StoreException.NewerBackup -> R.string.error_newer_backup
    is BackupFiles.TooLarge -> R.string.error_large_backup
    is IOException -> R.string.error_file
    is StoreException.NotFound -> R.string.error_not_found
    is StoreException.EmptyText -> R.string.error_empty
    is StoreException.InvalidGame -> R.string.error_game
    is StoreException.NotEnoughPoints -> R.string.error_points
    else -> R.string.error_storage
}

/** Une lecture complète de la base. */
private data class Snapshot(
    val lists: List<ListSummary>,
    val detail: ListDetail?,
    val due: Map<String, Due>,
    val today: Today,
    val dayStart: Int,
    val game: Game?,
    val rewards: List<Reward>,
    val inGame: Set<String>,
    val theme: Theme,
    val access: AlertAccess,
)

private fun nextDay(now: Long, dayStart: Int): Long {
    val zone = ZoneId.systemDefault()
    val local = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
    val start = local.toLocalDate().atTime(LocalTime.MIDNIGHT.plusMinutes(dayStart.toLong()))
    return (if (start > local) start else start.plusDays(1)).atZone(zone).toInstant().toEpochMilli()
}

private fun UiState.withoutLate(alert: Alert) = copy(today = today?.let { it.copy(late = it.late - alert) })

private fun UiState.withItems(change: (List<Item>) -> List<Item>) =
    copy(detail = detail?.let { it.copy(items = change(it.items)) })

fun <T> List<T>.moved(toIndex: Int, match: (T) -> Boolean): List<T> {
    val from = indexOfFirst(match)
    if (from < 0) return this
    return toMutableList().apply { add(toIndex.coerceIn(0, lastIndex), removeAt(from)) }
}
