package com.celidur.tempomoi

import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import java.io.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Date
import java.time.format.TextStyle as DayStyle
import uniffi.tempomoi_ffi.Reminder
import uniffi.tempomoi_ffi.Repeat

/** Ce que vise un rappel : une liste entière quand `itemId` est `null`. */
data class ReminderTarget(val listId: String, val itemId: String?, val name: String) : Serializable

enum class RepeatMode(val label: Int) {
    NEVER(R.string.repeat_never),
    DAILY(R.string.repeat_daily),
    DAYS(R.string.repeat_days),
    WEEKDAYS(R.string.repeat_weekdays),
    MONTHLY(R.string.repeat_monthly),
}

/** Saisie en cours. `reminderId` vaut `null` pour un nouveau rappel. */
data class ReminderForm(
    val reminderId: String?,
    val start: LocalDateTime,
    val mode: RepeatMode = RepeatMode.NEVER,
    val every: String = "2",
    val weekdays: Set<Int> = setOf(start.dayOfWeek.value),
    val alarm: Boolean = false,
) : Serializable {
    /** `null` tant que la répétition est incomplète. */
    val repeat: Repeat?
        get() = when (mode) {
            RepeatMode.NEVER -> Repeat.Never
            RepeatMode.DAILY -> Repeat.Days(1u)
            RepeatMode.DAYS -> every.toUIntOrNull()?.takeIf { it in 1u..3650u }?.let(Repeat::Days)
            RepeatMode.WEEKDAYS ->
                if (weekdays.isEmpty()) null else Repeat.Weekdays(weekdays.sorted().map(Int::toByte).toByteArray())
            RepeatMode.MONTHLY -> Repeat.Monthly
        }

    val neverRings: Boolean get() = mode == RepeatMode.NEVER && !start.isAfter(LocalDateTime.now())

    companion object {
        /** Propose la prochaine heure ronde, à une heure d'ici au moins. */
        fun new() = ReminderForm(null, LocalDateTime.now().truncatedTo(ChronoUnit.HOURS).plusHours(2))

        fun of(reminder: Reminder): ReminderForm {
            val form = ReminderForm(reminder.id, LocalDateTime.parse(reminder.startsAt), alarm = reminder.alarm)
            return when (val repeat = reminder.repeat) {
                is Repeat.Never -> form
                is Repeat.Days ->
                    if (repeat.every == 1u) form.copy(mode = RepeatMode.DAILY)
                    else form.copy(mode = RepeatMode.DAYS, every = repeat.every.toString())
                is Repeat.Weekdays -> form.copy(mode = RepeatMode.WEEKDAYS, weekdays = repeat.days.map(Byte::toInt).toSet())
                is Repeat.Monthly -> form.copy(mode = RepeatMode.MONTHLY)
            }
        }
    }
}

@Composable
fun ReminderSheet(target: ReminderTarget, access: AlertAccess, model: AppViewModel, onDismiss: () -> Unit) {
    var saved by rememberSaveable { mutableStateOf<ReminderForm?>(null) }
    var tooLate by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(target) { if (saved == null) saved = model.reminderForm(target) }

    FormSheet(stringResource(R.string.reminder), onDismiss) { close ->
        Text(target.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val form = saved ?: return@FormSheet
        val edit = { change: ReminderForm ->
            saved = change
            tooLate = false
        }

        DateAndTime(form.start) { edit(form.copy(start = it)) }
        if (tooLate) Text(
            stringResource(R.string.reminder_past),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
        Choices(R.string.repeat, 8) {
            RepeatMode.entries.forEach {
                FilterChip(it == form.mode, { edit(form.copy(mode = it)) }, { Text(stringResource(it.label)) })
            }
        }
        if (form.mode == RepeatMode.DAYS) OutlinedTextField(
            form.every,
            { edit(form.copy(every = it.filter(Char::isDigit).take(4))) },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.days_between)) },
            isError = form.repeat == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            singleLine = true,
        )
        if (form.mode == RepeatMode.WEEKDAYS) Weekdays(form.weekdays) { edit(form.copy(weekdays = it)) }
        AlarmSwitch(form.alarm) { edit(form.copy(alarm = it)) }
        AccessNotice(access, form.alarm)

        SaveButton(form.repeat != null) {
            val repeat = form.repeat
            if (form.neverRings) {
                tooLate = true
            } else if (repeat != null) {
                model.setReminder(target, form.start, repeat, form.alarm)
                close()
            }
        }
        form.reminderId?.let { id ->
            TextButton({ model.removeReminder(id); close() }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.remove_reminder), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateAndTime(start: LocalDateTime, onChange: (LocalDateTime) -> Unit) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).format(start)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PickerButton(R.string.date, date) { pickingDate = true }
        PickerButton(R.string.time, timeText(start.atZone(ZoneId.systemDefault()).toInstant())) { pickingTime = true }
    }

    // Le calendrier de Material compte en jours UTC.
    if (pickingDate) {
        val state = rememberDatePickerState(start.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            { pickingDate = false },
            confirmButton = {
                ConfirmButton {
                    pickingDate = false
                    state.selectedDateMillis?.let {
                        val day = Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()
                        onChange(day.atTime(start.toLocalTime()))
                    }
                }
            },
            dismissButton = { CancelButton { pickingDate = false } },
        ) { DatePicker(state) }
    }
    if (pickingTime) TimeDialog(start.toLocalTime(), { pickingTime = false }) { onChange(start.toLocalDate().atTime(it)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(time: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(time.hour, time.minute, DateFormat.is24HourFormat(LocalContext.current))
    TimePickerDialog(
        onDismiss,
        confirmButton = {
            ConfirmButton {
                onDismiss()
                onPick(LocalTime.of(state.hour, state.minute))
            }
        },
        title = { Text(stringResource(R.string.time)) },
        dismissButton = { CancelButton(onDismiss) },
    ) { TimePicker(state) }
}

@Composable
fun PickerButton(label: Int, value: String, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Text(stringResource(label), Modifier.padding(end = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
    }

@Composable
private fun Weekdays(selected: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        DayOfWeek.entries.forEach { day ->
            val on = day.value in selected
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (on) colors.primary else colors.surfaceContainerHigh)
                    .toggleable(on, role = Role.Checkbox) {
                        onChange(if (it) selected + day.value else selected - day.value)
                    }
                    .semantics { contentDescription = day.getDisplayName(DayStyle.FULL, locale) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    day.getDisplayName(DayStyle.NARROW_STANDALONE, locale),
                    Modifier.clearAndSetSemantics {},
                    color = if (on) colors.onPrimary else colors.onSurface,
                )
            }
        }
    }
}

@Composable
private fun AlarmSwitch(on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.alarm))
        Text(
            stringResource(R.string.alarm_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Switch(on, onCheckedChange = null)
}

/** Dit ce qui empêchera l'alerte de sonner, ou de sonner à l'heure, et mène au bon réglage. */
@Composable
private fun AccessNotice(access: AlertAccess, alarm: Boolean) {
    val (text, page) = when {
        alarm && !access.exact -> R.string.alarm_off to SettingsPage.EXACT_ALARMS
        alarm && access.alarms -> return
        !access.notifications -> R.string.notifications_off to SettingsPage.NOTIFICATIONS
        alarm -> R.string.alarm_off to SettingsPage.NOTIFICATIONS
        !access.exact -> R.string.exact_off to SettingsPage.EXACT_ALARMS
        else -> return
    }
    val openSettings = rememberSettingsLauncher()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(text),
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton({ openSettings(page) }) {
            Text(stringResource(if (page == SettingsPage.EXACT_ALARMS) R.string.allow else R.string.open_settings))
        }
    }
}

enum class SettingsPage { NOTIFICATIONS, EXACT_ALARMS }

@Composable
fun rememberSettingsLauncher(): (SettingsPage) -> Unit {
    val context = LocalContext.current
    return { page ->
        context.startActivity(
            when (page) {
                SettingsPage.NOTIFICATIONS ->
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                // Le réglage n'existe que depuis Android 12, comme l'autorisation.
                SettingsPage.EXACT_ALARMS ->
                    Intent("android.settings.REQUEST_SCHEDULE_EXACT_ALARM", "package:${context.packageName}".toUri())
            },
        )
    }
}

val Due.icon get() = if (alarm) R.drawable.ic_alarm else R.drawable.ic_bell

/** Cloche ou réveil, et prochaine échéance, sous le nom de ce que vise le rappel. */
@Composable
fun DueLabel(due: Due, style: TextStyle = MaterialTheme.typography.bodySmall) =
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = MaterialTheme.colorScheme.primary
        val label = stringResource(if (due.alarm) R.string.alarm else R.string.reminder)
        Icon(painterResource(due.icon), label, Modifier.size(14.dp), color)
        Text(dueText(due), color = color, style = style)
    }

@Composable
fun dueText(due: Due): String {
    val day = when (due.daysAway) {
        -1L -> stringResource(R.string.yesterday)
        0L -> stringResource(R.string.today)
        1L -> stringResource(R.string.tomorrow)
        else -> DateUtils.formatDateTime(
            LocalContext.current,
            due.atMillis,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL,
        ).replaceFirstChar(Char::titlecase)
    }
    return stringResource(R.string.due, day, timeText(Instant.ofEpochMilli(due.atMillis)))
}

/** Suit le réglage 12 ou 24 heures du téléphone. */
@Composable
fun timeText(at: Instant): String = DateFormat.getTimeFormat(LocalContext.current).format(Date.from(at))

/** `daysAway` est calculé à la lecture : l'affichage suit donc le changement de jour. */
data class Due(val atMillis: Long, val daysAway: Long, val alarm: Boolean) {
    constructor(atMillis: Long, alarm: Boolean) : this(
        atMillis,
        ChronoUnit.DAYS.between(
            LocalDate.now(),
            Instant.ofEpochMilli(atMillis).atZone(ZoneId.systemDefault()).toLocalDate(),
        ),
        alarm,
    )
}
