package org.futo.inputmethod.latin.uix.settings.pages

import android.app.Activity

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.ModelSelection
import org.futo.inputmethod.latin.uix.VOICE_INPUT_ENGINE
import org.futo.inputmethod.latin.uix.VOICE_INPUT_MODEL_ID
import org.futo.inputmethod.latin.uix.setSettingBlocking
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.voiceinput.shared.provisioning.CatalogEntry
import org.futo.voiceinput.shared.provisioning.CatalogInstallCoordinator
import org.futo.voiceinput.shared.provisioning.ModelFamily
import org.futo.voiceinput.shared.provisioning.ModelInstallState
import org.futo.voiceinput.shared.provisioning.ModelCatalog
import org.futo.voiceinput.shared.provisioning.ModelPickerPolicy
import org.futo.voiceinput.shared.provisioning.WhisperStore
import java.util.Locale

private data class PendingDelete(val entry: CatalogEntry, val replacement: String? = null)

@Composable
fun ModelPickerScreen(navController: NavHostController, setup: Boolean = false) {
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val coordinator = remember { ModelSelection.coordinator(context) }
    val state by coordinator.state.collectAsState()
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { coordinator.observe() }
    }

    var setupModel by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.status, state.entryId, setupModel) {
        if (setup && setupModel == state.entryId && state.status == CatalogInstallCoordinator.Status.Installed) {
            ModelCatalog.byId(state.entryId)?.let { ModelSelection.apply(context, it) }
            (context as? Activity)?.finish()
        }
    }

    var revision by remember { mutableStateOf(0) }
    val installations = remember(state.status, state.entryId, revision) { coordinator.installations() }
    val installed = remember(installations, revision, locale) {
        ModelSelection.installedIds(context, locale, installations.filterValues { it != ModelInstallState.Missing }.keys)
    }
    val activeId = remember(installed, revision) {
        ModelSelection.selectedId(context, installed)
    }

    var pending by remember { mutableStateOf<PendingDelete?>(null) }
    pending?.let { request ->
        val others = installed.filter { it != request.entry.id && ModelPickerPolicy.isUserInstalled(it) }.sorted()
        when {
            request.replacement != null -> AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(R.string.model_picker_delete_title)) },
                text = { Text(stringResource(R.string.model_picker_delete_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        deleteEntry(context, request.entry)
                        if (request.replacement == ModelSelection.LEGACY_IMPORTED_ID) ModelSelection.applyLegacy(context)
                        else ModelCatalog.byId(request.replacement)?.let { ModelSelection.apply(context, it) }
                        revision++
                        pending = null
                    }) { Text(stringResource(R.string.model_picker_delete)) }
                },
                dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } }
            )
            others.isNotEmpty() && request.entry.id == activeId -> AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(R.string.model_picker_choose_replacement)) },
                text = {
                    Column {
                        others.forEach { id ->
                            TextButton(onClick = { pending = request.copy(replacement = id) }) {
                                Text(ModelCatalog.byId(id)?.displayName
                                    ?: stringResource(R.string.model_picker_imported))
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } }
            )
            else -> AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(R.string.model_picker_delete_title)) },
                text = {
                    val last = ModelPickerPolicy.deletion(request.entry.id, installed) ==
                        ModelPickerPolicy.Deletion.LastModelOpensSetup
                    Text(stringResource(R.string.model_picker_delete_body) +
                        if (last) "\n" + stringResource(R.string.model_picker_last_body) else "")
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (request.entry.id == activeId) {
                            context.setSettingBlocking(VOICE_INPUT_MODEL_ID.key, "")
                            context.setSettingBlocking(VOICE_INPUT_ENGINE.key, VOICE_INPUT_ENGINE.default)
                        }
                        deleteEntry(context, request.entry)
                        revision++
                        pending = null
                    }) { Text(stringResource(R.string.model_picker_delete)) }
                },
                dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } }
            )
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(stringResource(R.string.model_picker_title), showBack = true, navController)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ModelCatalog.entries.groupBy { it.family }.forEach { (family, models) ->
                FamilyHeading(family.name)
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column {
                        models.forEachIndexed { index, entry ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surface)
                            ModelRow(entry, installations.getValue(entry.id), entry.id == activeId, state, setup,
                                onSelect = {
                                    ModelSelection.apply(context, entry)
                                    revision++
                                    if (setup) (context as? Activity)?.finish()
                                },
                                onDownload = {
                                    if (setup) setupModel = entry.id
                                    coordinator.start(entry, replace = installations[entry.id] == ModelInstallState.UpdateAvailable)
                                },
                                onRetry = coordinator::retry,
                                onCancel = coordinator::cancel,
                                onDelete = { pending = PendingDelete(entry) })
                        }
                    }
                }
            }
            if (ModelSelection.LEGACY_IMPORTED_ID in installed) {
                val active = activeId == ModelSelection.LEGACY_IMPORTED_ID
                FamilyHeading(stringResource(R.string.model_picker_imports))
                Surface(shape = MaterialTheme.shapes.extraLarge, color = rowColor(active)) {
                    Row(Modifier.fillMaxWidth().clickable {
                        ModelSelection.applyLegacy(context)
                        revision++
                        if (setup) (context as? Activity)?.finish()
                    }.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        ModelIcon(active)
                        Column {
                            Text(stringResource(R.string.model_picker_import_name), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(if (active) R.string.model_picker_active else R.string.model_picker_installed),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FamilyHeading(name: String) {
    Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 18.dp, bottom = 8.dp).semantics { heading() })
}

@Composable
private fun rowColor(active: Boolean) = with(MaterialTheme.colorScheme) {
    if (active) primaryContainer else surfaceContainerLow
}

@Composable
private fun ModelIcon(active: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = Modifier.size(40.dp), shape = CircleShape,
        color = if (active) colors.primary else colors.surfaceContainerHighest,
        contentColor = if (active) colors.onPrimary else colors.onSurfaceVariant) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.mic), contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ModelRow(
    entry: CatalogEntry,
    installation: ModelInstallState,
    active: Boolean,
    transfer: CatalogInstallCoordinator.JobState,
    setup: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val job = transfer.takeIf { it.entryId == entry.id }
    val busy = job?.status?.inProgress == true
    val failed = job?.status == CatalogInstallCoordinator.Status.Failed && when (installation) {
        ModelInstallState.Missing -> !job.replace
        ModelInstallState.UpdateAvailable -> job.replace
        ModelInstallState.Current -> false
    }
    val installed = installation != ModelInstallState.Missing
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val select = installed && (!active || setup)
    val size = stringResource(R.string.model_picker_size, (entry.totalBytes / 1_000_000).toInt())
    val status = when {
        active -> R.string.model_picker_active
        entry.builtIn -> R.string.model_picker_included
        installed -> R.string.model_picker_installed
        entry.recommended -> R.string.model_picker_recommended
        else -> null
    }
    Surface(color = rowColor(active)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(
                onClickLabel = stringResource(if (select) R.string.model_picker_select else R.string.model_picker_details)
            ) { if (select) onSelect() else details = true }
                .heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ModelIcon(active)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(entry.variantName, style = MaterialTheme.typography.titleMedium)
                    val metadata = listOfNotNull(status?.let { stringResource(it) }, size.takeIf { entry.downloadable })
                    Text(metadata.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
                    if (entry.trueStreaming) {
                        Surface(shape = MaterialTheme.shapes.small, color = if (active) colors.surface else colors.surfaceContainerHighest) {
                            Text(stringResource(R.string.model_picker_capability_streaming), Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                when {
                    busy && job?.status == CatalogInstallCoordinator.Status.Verifying -> Unit
                    busy -> IconButton(onClick = onCancel) {
                        Icon(painterResource(R.drawable.close), stringResource(R.string.model_picker_cancel))
                    }
                    failed -> TextButton(onClick = onRetry) { Text(stringResource(R.string.model_picker_retry)) }
                    installation == ModelInstallState.UpdateAvailable -> TextButton(onClick = onDownload,
                        enabled = !transfer.status.inProgress) { Text(stringResource(R.string.model_picker_update)) }
                    !installed -> IconButton(onClick = onDownload, enabled = !transfer.status.inProgress) {
                        Icon(painterResource(R.drawable.model_download), stringResource(R.string.model_picker_download_model, entry.displayName),
                            tint = if (transfer.status.inProgress) colors.onSurface.copy(alpha = 0.38f) else colors.primary)
                    }
                }
                if (installed) Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.more_horizontal), stringResource(R.string.model_picker_more, entry.displayName))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.model_picker_details)) },
                            onClick = { menu = false; details = true })
                        if (select) DropdownMenuItem(text = { Text(stringResource(R.string.model_picker_select)) },
                            onClick = { menu = false; onSelect() })
                        if (entry.downloadable) DropdownMenuItem(text = { Text(stringResource(R.string.model_picker_delete)) },
                            enabled = !busy, onClick = { menu = false; onDelete() })
                    }
                }
            }
            if (busy && job != null) {
                val downloading = job.status == CatalogInstallCoordinator.Status.Downloading
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(when (job.status) {
                        CatalogInstallCoordinator.Status.Queued -> stringResource(R.string.model_picker_queued)
                        CatalogInstallCoordinator.Status.Verifying -> stringResource(R.string.model_picker_verifying)
                        else -> stringResource(R.string.model_picker_progress, (job.bytes / 1_000_000).toInt(), (entry.totalBytes / 1_000_000).toInt())
                    }, style = MaterialTheme.typography.labelSmall)
                    if (downloading) LinearProgressIndicator(
                        progress = { (job.bytes.toFloat() / entry.totalBytes).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    ) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            } else if (failed) Text(stringResource(R.string.model_picker_error, job?.error.orEmpty()),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (details) AlertDialog(onDismissRequest = { details = false },
        title = { Text(entry.displayName) },
        text = { Text(stringResource(R.string.model_picker_license, entry.license)) },
        confirmButton = { TextButton(onClick = { details = false }) { Text(stringResource(android.R.string.ok)) } })
}

private fun deleteEntry(context: android.content.Context, entry: CatalogEntry) {
    val filesDir = context.filesDir
    if (entry.family != ModelFamily.Whisper) {
        entry.sherpaStore(filesDir).delete()
    } else {
        val artifact = entry.artifacts.singleOrNull()
        if (artifact != null && entry.targetFileName != null)
            WhisperStore(filesDir, artifact, entry.targetFileName!!).delete()
    }
}
