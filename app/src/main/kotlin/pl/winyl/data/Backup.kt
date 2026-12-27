package pl.winyl.data

import android.content.ContentResolver
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.winyl.core.archive.ArchiveDamaged
import pl.winyl.ui.BackupUi

/** Eksport i import kolekcji. Trwają w [scope] procesu, więc wyjście z ustawień ich nie przerywa. */
class Backup(private val scope: CoroutineScope, private val library: Library, private val resolver: ContentResolver) {
    private val mutableState = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val state: StateFlow<BackupUi> = mutableState.asStateFlow()

    fun exportTo(file: Uri) = run {
        var isDone = false
        try {
            val out = resolver.openOutputStream(file, "wt") ?: throw IOException()
            BackupUi.Exported(out.use { library.exportTo(it) }).also { isDone = true }
        } finally {
            // Przerwany zapis zostawia plik, który wygląda jak cała kopia.
            if (!isDone) runCatching { DocumentsContract.deleteDocument(resolver, file) }
        }
    }

    fun importFrom(file: Uri) = run {
        val input = resolver.openInputStream(file) ?: throw IOException()
        BackupUi.Imported(input.use { library.importFrom(it) })
    }

    /** Po wyjściu z ustawień stary wynik nic już nie mówi. */
    fun forgetResult() {
        if (state.value != BackupUi.Working) mutableState.value = BackupUi.Idle
    }

    private fun run(action: suspend () -> BackupUi) {
        if (state.value == BackupUi.Working) return
        mutableState.value = BackupUi.Working
        scope.launch {
            mutableState.value = try {
                withContext(Dispatchers.IO) { action() }
            } catch (_: ArchiveDamaged) {
                BackupUi.Damaged
            } catch (_: IOException) {
                BackupUi.FileFailed
            } catch (_: SQLiteException) {
                // Najczęściej brak miejsca na telefonie.
                BackupUi.FileFailed
            } catch (_: IllegalArgumentException) {
                // Eksport odmawia zapisania danych, których potem nie dałoby się odczytać.
                BackupUi.FileFailed
            }
        }
    }
}
