package com.celidur.tempomoi

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import uniffi.tempomoi_ffi.ImportSummary

/** Fichiers choisis dans le sélecteur du système, qui donne accès à eux seuls. */
class BackupFiles(private val app: Application) {
    class TooLarge : IOException()

    // NonCancellable : quitter l'app pendant l'écriture laisserait un fichier coupé.
    suspend fun write(uri: Uri, text: String) = withContext(NonCancellable + Dispatchers.IO) {
        guarded {
            // « wt » vide d'abord un fichier existant, plus long que le nouveau.
            val output = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Fichier inaccessible")
            output.use { it.write(text.toByteArray()) }
        }
    }

    suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
        guarded {
            if ((size(uri) ?: 0) > MAX_SIZE) throw TooLarge()
            val input = app.contentResolver.openInputStream(uri) ?: throw IOException("Fichier inaccessible")
            // La taille annoncée peut manquer ou être fausse.
            input.use {
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    bytes.write(buffer, 0, count)
                    if (bytes.size() > MAX_SIZE) throw TooLarge()
                }
                bytes.toString("UTF-8")
            }
        }
    }

    private fun size(uri: Uri): Long? =
        app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }

    /** Les apps qui fournissent les fichiers, comme un stockage en ligne, lancent toutes sortes d'erreurs. */
    private inline fun <T> guarded(block: () -> T): T =
        try {
            block()
        } catch (e: RuntimeException) {
            throw IOException(e)
        }

    companion object {
        const val MAX_SIZE = 20 * 1024 * 1024
    }
}

sealed interface BackupResult {
    data object Exported : BackupResult
    data class Imported(val summary: ImportSummary) : BackupResult
    data class Failed(val text: Int) : BackupResult
}

@Composable
fun BackupSection(busy: Boolean, model: AppViewModel) {
    val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { it?.let(model::exportTo) }
    val import = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::importFrom) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.backup),
            Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        OutlinedButton({ export.open("TempoMoi-${LocalDate.now()}.json", model) }, Modifier.fillMaxWidth(), !busy) {
            Text(stringResource(R.string.export_data))
        }
        Text(
            stringResource(R.string.export_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        // Tous les types : beaucoup d'apps ne reconnaissent pas le JSON et griseraient le fichier.
        OutlinedButton({ import.open(arrayOf("*/*"), model) }, Modifier.fillMaxWidth(), !busy) {
            Text(stringResource(R.string.import_file))
        }
    }
}

private fun <I> ManagedActivityResultLauncher<I, Uri?>.open(input: I, model: AppViewModel) =
    try {
        launch(input)
    } catch (_: ActivityNotFoundException) {
        model.show(BackupResult.Failed(R.string.error_no_picker))
    }

/** Une fenêtre plutôt qu'un message en bas de l'écran, que la feuille des réglages cacherait. */
@Composable
fun BackupDialog(result: BackupResult, onDismiss: () -> Unit) = AlertDialog(
    onDismiss,
    confirmButton = { ConfirmButton(onDismiss) },
    title = { Text(stringResource(R.string.backup)) },
    text = {
        Text(
            when (result) {
                BackupResult.Exported -> stringResource(R.string.exported)
                is BackupResult.Imported -> importText(result.summary)
                is BackupResult.Failed -> stringResource(result.text)
            },
        )
    },
)

@Composable
private fun importText(summary: ImportSummary): String {
    val counts = listOf(
        R.plurals.count_lists to summary.lists.toInt(),
        R.plurals.count_items to summary.items.toInt(),
        R.plurals.count_reminders to summary.reminders.toInt(),
    ).filter { it.second > 0 }
    val total = counts.sumOf { it.second }
    val names = counts.map { (text, count) -> pluralStringResource(text, count, count) }
    val changes = if (total == 0) stringResource(R.string.import_nothing) else {
        val onlyLists = counts.all { it.first == R.plurals.count_lists }
        pluralStringResource(
            if (onlyLists) R.plurals.imported_lists else R.plurals.imported,
            total,
            android.icu.text.ListFormatter.getInstance(LocalConfiguration.current.locales[0]).format(names),
        )
    }
    return if (summary.game) "$changes ${stringResource(R.string.import_game)}" else changes
}
