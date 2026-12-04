package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.VoiceTranscriptHistory
import org.futo.inputmethod.latin.uix.copyVoiceTranscript
import org.futo.inputmethod.latin.uix.settings.ScreenTitle

@Composable
internal fun VoiceTranscriptHistoryScreen(navController: NavHostController) {
    val context = LocalContext.current
    val history = remember(context) { VoiceTranscriptHistory(context) }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<VoiceTranscriptHistory.Entry>()) }
    var busy by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<Int?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    suspend fun reload(error: Int? = null) {
        val latest = withContext(Dispatchers.IO) { history.latest() }
        entries = latest.orEmpty()
        status = error ?: if (latest == null) R.string.voice_transcript_history_read_failed else null
        busy = false
    }

    fun update(operation: () -> Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) { operation() }
            reload(if (saved) null else R.string.voice_transcript_history_delete_failed)
        }
    }

    LaunchedEffect(history) { reload() }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.voice_transcript_history_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    update(history::clear)
                }) { Text(stringResource(R.string.voice_transcript_history_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(stringResource(R.string.voice_transcript_history_title), showBack = true, navController)
        status?.let {
            Text(
                stringResource(it),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (entries.isEmpty() && !busy && status == null) {
            Text(
                stringResource(R.string.voice_transcript_history_empty),
                Modifier.padding(16.dp)
            )
        }
        if (entries.isNotEmpty()) {
            TextButton(onClick = { confirmClear = true }, enabled = !busy) {
                Text(stringResource(R.string.voice_transcript_history_clear))
            }
        }
        LazyColumn {
            items(entries, key = { it.id }) { entry ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(entry.text, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            status = if (copyVoiceTranscript(context, entry.text)) {
                                R.string.voice_transcript_history_copied
                            } else {
                                R.string.voice_transcript_history_copy_failed
                            }
                        }) { Text(stringResource(R.string.voice_transcript_history_copy)) }
                        TextButton(onClick = { update { history.delete(entry.id) } }, enabled = !busy) {
                            Text(stringResource(R.string.voice_transcript_history_delete))
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
