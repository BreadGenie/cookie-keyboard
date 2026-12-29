package org.futo.voiceinput.shared.provisioning

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import java.io.File
import java.io.IOException

/**
 * App-managed install of curated catalog entries using Android's DownloadManager.
 *
 * The system service owns the network transfer. Android requires INTERNET
 * permission for this API. A download continues after the picker goes
 * away. Progress is observable, cancellation removes the transfer, retry
 * re-enqueues it, and a model becomes installed only after the pinned SHA-256
 * verification in the owning store succeeds. An explicit update stages its
 * verified replacement before the working model is touched.
 */
class CatalogInstallCoordinator private constructor(private val context: Context) {
    enum class Status {
        Idle, Queued, Downloading, Verifying, Installed, Failed, Cancelled;

        val inProgress: Boolean get() = this == Queued || this == Downloading || this == Verifying
    }

    data class JobState(
        val entryId: String,
        val status: Status,
        val bytes: Long = 0,
        val total: Long = 0,
        val replace: Boolean = false,
        val error: String? = null,
    )

    private val manager = context.getSystemService(DownloadManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(JobState("", Status.Idle))
    val state: StateFlow<JobState> = mutableState.asStateFlow()

    private data class Persisted(val entryId: String, val replace: Boolean, val ids: LongArray)

    private fun persist(job: Persisted) = prefs.edit()
        .putString(KEY_ENTRY, job.entryId)
        .putBoolean(KEY_REPLACE, job.replace)
        .putString(KEY_IDS, job.ids.joinToString(","))
        .apply()

    private fun clearPersisted() = prefs.edit().clear().apply()

    private fun restored(): Persisted? {
        val id = prefs.getString(KEY_ENTRY, null) ?: return null
        val ids = prefs.getString(KEY_IDS, "")!!.split(',')
            .filter { it.isNotBlank() }.mapNotNull { it.toLongOrNull() }.toLongArray()
        return if (ids.isEmpty()) null else Persisted(id, prefs.getBoolean(KEY_REPLACE, false), ids)
    }

    private fun downloaded(entry: CatalogEntry, artifact: CatalogArtifact): File =
        File(externalRoot(entry), artifact.name)

    private fun externalRoot(entry: CatalogEntry): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "voice-models/${entry.id}")

    fun installations(): Map<String, ModelInstallState> =
        ModelCatalog.entries.associate { it.id to it.installation(context.filesDir) }

    fun installedIds(): Set<String> = installations().filterValues { it != ModelInstallState.Missing }.keys

    /** Recheck the verified receipt before queuing any network traffic. */
    @Synchronized fun start(entry: CatalogEntry, replace: Boolean = false) {
        if (mutableState.value.status.inProgress) return
        if (restored() != null && mutableState.value.status != Status.Failed) return
        val required = if (replace) ModelInstallState.UpdateAvailable else ModelInstallState.Missing
        if (!entry.downloadable || entry.installation(context.filesDir) != required) return
        if (manager == null) {
            mutableState.value = JobState(entry.id, Status.Failed, error = "Download manager unavailable")
            return
        }
        val root = externalRoot(entry)
        val ids = mutableListOf<Long>()
        try {
            cancelPersisted()
            root.deleteRecursively()
            check(root.mkdirs()) { "Cannot create download directory" }
            entry.artifacts.forEach { artifact ->
                val request = DownloadManager.Request(Uri.parse(artifact.url))
                    .setTitle(entry.displayName)
                    .setDescription(artifact.name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_HIDDEN)
                    .setDestinationInExternalFilesDir(
                        context, Environment.DIRECTORY_DOWNLOADS, "voice-models/${entry.id}/${artifact.name}")
                val id = manager.enqueue(request)
                check(id >= 0) { "Download could not be queued" }
                ids.add(id)
            }
            persist(Persisted(entry.id, replace, ids.toLongArray()))
            mutableState.value = JobState(entry.id, Status.Queued, total = entry.totalBytes, replace = replace)
        } catch (e: Exception) {
            if (ids.isNotEmpty()) runCatching { manager.remove(*ids.toLongArray()) }
            root.deleteRecursively()
            mutableState.value = JobState(entry.id, Status.Failed, replace = replace,
                error = e.message ?: "Download could not be queued")
        }
    }

    /** Cancel the active transfer and discard its untrusted partial bytes. */
    @Synchronized fun cancel() {
        val job = restored() ?: run {
            mutableState.value = JobState(mutableState.value.entryId, Status.Cancelled)
            return
        }
        cancelPersisted()
        ModelCatalog.byId(job.entryId)?.let { externalRoot(it).deleteRecursively() }
        mutableState.value = JobState(job.entryId, Status.Cancelled, replace = job.replace)
    }

    @Synchronized fun retry() {
        val job = mutableState.value
        if (job.status != Status.Failed) return
        start(ModelCatalog.byId(job.entryId) ?: return, job.replace)
    }

    private fun cancelPersisted() {
        restored()?.ids?.let { ids -> manager?.remove(*ids) }
        clearPersisted()
    }

    /** Poll progress; finalize verified downloads. Safe to call repeatedly. */
    @Synchronized fun refresh() {
        val job = restored() ?: return
        if (mutableState.value.status == Status.Failed && mutableState.value.entryId == job.entryId) return
        val entry = ModelCatalog.byId(job.entryId) ?: run { clearPersisted(); return }
        if (manager == null) return
        val query = DownloadManager.Query().setFilterById(*job.ids)
        var bytes = 0L
        var total = 0L
        var complete = true
        var failure: String? = null
        manager.query(query)?.use { cursor ->
            val statusCol = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val reasonCol = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
            val soFarCol = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val seen = HashSet<Long>()
            while (cursor.moveToNext()) {
                val status = cursor.getInt(statusCol)
                bytes += cursor.getLong(soFarCol)
                total += cursor.getLong(totalCol).coerceAtLeast(0)
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> Unit
                    DownloadManager.STATUS_FAILED -> {
                        complete = false
                        failure = "Download failed (${cursor.getInt(reasonCol)})"
                    }
                    else -> complete = false
                }
                seen += cursor.getLong(cursor.getColumnIndex(DownloadManager.COLUMN_ID))
            }
            if (seen.size != job.ids.size) failure = "Download missing"
        } ?: run { failure = "Download status unavailable" }
        if (failure != null) {
            mutableState.value = JobState(entry.id, Status.Failed, bytes, total, job.replace, failure)
            return
        }
        mutableState.value = JobState(
            entry.id, if (complete) Status.Verifying else Status.Downloading, bytes, total, job.replace)
        if (complete) finalize(entry, job.replace, total)
    }

    private fun finalize(entry: CatalogEntry, replace: Boolean, total: Long) {
        try {
            when (entry.family) {
                ModelFamily.Parakeet, ModelFamily.Cohere -> {
                    val store = entry.sherpaStore(context.filesDir)
                    val sources = entry.artifacts.map<CatalogArtifact, () -> java.io.InputStream> { artifact ->
                        val file = downloaded(entry, artifact)
                        if (!file.isFile) throw IOException("Missing downloaded ${artifact.name}")
                        file::inputStream
                    }
                    store.importFiles(sources,
                        { _, _ -> Unit },
                        { /* cancellation is checked by poll/cancel before finalize */ },
                        force = replace)
                }
                ModelFamily.Whisper -> {
                    val artifact = entry.artifacts.single()
                    val file = downloaded(entry, artifact)
                    if (!file.isFile) throw IOException("Missing downloaded ${artifact.name}")
                    WhisperStore(context.filesDir, artifact, entry.targetFileName!!)
                        .install({ file.inputStream() }, force = replace)
                }
            }
            runCatching { manager?.remove(*checkNotNull(restored()).ids) }
            externalRoot(entry).deleteRecursively()
            clearPersisted()
            mutableState.value = JobState(entry.id, Status.Installed, total, total, replace)
        } catch (e: Exception) {
            mutableState.value = JobState(entry.id, Status.Failed, total, total, replace,
                e.message ?: "Verification failed")
        }
    }

    /** Observe transfers in the caller's scope; keeps watching after a new download starts. */
    suspend fun observe() {
        while (currentCoroutineContext().isActive) {
            if (restored() != null) refresh()
            delay(1000)
        }
    }

    companion object {
        private const val PREFS = "voice_model_download"
        private const val KEY_ENTRY = "entry"
        private const val KEY_REPLACE = "replace"
        private const val KEY_IDS = "ids"

        @Volatile private var instance: CatalogInstallCoordinator? = null
        fun get(context: Context): CatalogInstallCoordinator =
            instance ?: synchronized(this) {
                instance ?: CatalogInstallCoordinator(context.applicationContext).also { instance = it }
            }
    }
}
