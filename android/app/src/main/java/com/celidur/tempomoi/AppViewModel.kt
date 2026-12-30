package com.celidur.tempomoi

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.tempomoi_ffi.Item
import uniffi.tempomoi_ffi.ListDetail
import uniffi.tempomoi_ffi.ListKind
import uniffi.tempomoi_ffi.ListSummary
import uniffi.tempomoi_ffi.Repeat
import uniffi.tempomoi_ffi.Store
import uniffi.tempomoi_ffi.StoreException

data class UiState(
    /** `null` tant que la première lecture n'est pas finie. */
    val lists: List<ListSummary>? = null,
    val openId: String? = null,
    val detail: ListDetail? = null,
    val message: Message? = null,
    val loadFailed: Boolean = false,
    /** Prochaine échéance des rappels, par identifiant de liste ou d'élément. */
    val due: Map<String, Due> = emptyMap(),
    val access: AlertAccess = AlertAccess(notifications = true, exact = true),
    val permissionStep: PermissionStep? = null,
)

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
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(UiState(openId = saved[OPEN_ID]))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pendingWrites = 0

    init {
        viewModelScope.launch { reminders.changes.collect { read() } }
    }

    /** Première lecture, ou retour dans l'app : l'heure, le jour ou une autorisation ont pu changer. */
    fun onStart() {
        viewModelScope.launch {
            read()
            storage.run { reminders.refresh(this) }
        }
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

    fun updateList(id: String, name: String, color: String, icon: String) =
        write { updateList(id, name, color, icon) }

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

    fun setReminder(target: ReminderTarget, start: LocalDateTime, repeat: Repeat) =
        write(onDone = { _state.update { it.copy(permissionStep = PermissionStep.NOTIFICATIONS) } }) {
            val replaced = reminder(target.listId, target.itemId)
            setReminder(target.listId, target.itemId, start.toString(), repeat)
            replaced?.let { reminders.dismiss(it.id) }
        }

    fun removeReminder(id: String) =
        write {
            removeReminder(id)
            reminders.dismiss(id)
        }

    fun endPermissionStep() = _state.update { it.copy(permissionStep = null) }

    fun onNotificationsAnswered() {
        reload()
        if (!reminders.notificationsAllowed) {
            show(Message(R.string.reminder_saved_silent, settings = SettingsPage.NOTIFICATIONS))
        } else if (!reminders.exactAllowed && !reminders.exactAsked) {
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
            val result = attempt { storage.run { block().also { reminders.refresh(this) } } }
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
                val detail = try {
                    openId?.let(::list)
                } catch (_: StoreException.NotFound) {
                    null
                }
                val lists = lists()
                Triple(lists, detail, reminders.nextDue(this, lists))
            }
        }
        // Une lecture plus ancienne qu'une modification en cours annulerait son affichage.
        if (pendingWrites > 0) return
        result.onSuccess { (lists, detail, due) ->
            if (openId != null && detail == null && _state.value.openId == openId) close()
            _state.update {
                val current = detail != null && it.openId == openId
                it.copy(
                    lists = lists,
                    detail = if (current) detail else it.detail,
                    loadFailed = false,
                    due = due,
                    access = AlertAccess(reminders.notificationsAllowed, reminders.exactAllowed),
                )
            }
        }.onFailure {
            if (_state.value.lists == null) _state.update { it.copy(loadFailed = true) }
            else show(Message(it.messageId()))
        }
    }

    companion object {
        private const val OPEN_ID = "openId"

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TempoMoiApp
                AppViewModel(app.storage, app.reminders, createSavedStateHandle())
            }
        }
    }
}

private inline fun <T> attempt(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException || it is Error) throw it }

private fun Throwable.messageId() = when (this) {
    is StoreException.NotFound -> R.string.error_not_found
    is StoreException.EmptyText -> R.string.error_empty
    else -> R.string.error_storage
}

private fun UiState.withItems(change: (List<Item>) -> List<Item>) =
    copy(detail = detail?.let { it.copy(items = change(it.items)) })

fun <T> List<T>.moved(toIndex: Int, match: (T) -> Boolean): List<T> {
    val from = indexOfFirst(match)
    if (from < 0) return this
    return toMutableList().apply { add(toIndex.coerceIn(0, lastIndex), removeAt(from)) }
}
