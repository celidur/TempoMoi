package com.celidur.tempomoi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Garde une largeur lisible sur tablette et en paysage. */
fun Modifier.readableWidth() = fillMaxWidth().wrapContentWidth().widthIn(max = 640.dp).fillMaxWidth()

@Composable
fun EmptyState(icon: Int, title: String, text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(icon), null, Modifier.size(48.dp), MaterialTheme.colorScheme.outline)
        Text(title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        if (text.isNotEmpty()) Text(
            text,
            Modifier.widthIn(max = 320.dp).padding(bottom = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action()
    }
}

@Composable
fun LoadError(onRetry: () -> Unit) =
    EmptyState(R.drawable.ic_list, stringResource(R.string.error_open), "") {
        Button(onRetry) { Text(stringResource(R.string.retry)) }
    }

@Composable
fun ListMenu(description: String, onEdit: () -> Unit, onReminder: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton({ expanded = true }) { 
            Icon(painterResource(R.drawable.ic_more), description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.edit)) }, { expanded = false; onEdit() })
            DropdownMenuItem({ Text(stringResource(R.string.reminder)) }, { expanded = false; onReminder() })
            DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { expanded = false; onDelete() })
        }
    }
}

@Composable
fun ConfirmButton(onClick: () -> Unit) = TextButton(onClick) { Text(stringResource(R.string.ok)) }

@Composable
fun CancelButton(onClick: () -> Unit) = TextButton(onClick) { Text(stringResource(R.string.cancel)) }

/** Actions TalkBack qui remplacent le glisser-déposer. */
@Composable
fun moveActions(index: Int, count: Int, onMove: (Int) -> Unit): List<CustomAccessibilityAction> {
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    return buildList {
        if (index > 0) add(CustomAccessibilityAction(up) { onMove(index - 1); true })
        if (index < count - 1) add(CustomAccessibilityAction(down) { onMove(index + 1); true })
    }
}

/** Feuille de saisie. `content` reçoit de quoi la fermer avec son animation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismiss, sheetState = sheet) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            content { scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() } }
        }
    }
}
