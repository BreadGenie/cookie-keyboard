package org.futo.voiceinput.shared.provisioning

import java.io.File

/**
 * Curated, app-managed model catalog for the voice-input model picker.
 *
 * Only primary-source, pinned artifacts belong here. Every downloadable URL was
 * checked against the upstream source and every byte count against the served
 * Content-Length; SHA-256 pins are enforced at install time and nothing is
 * published as installed until every byte has been verified. No URL supplied by
 * the user is accepted (custom URL import stays deferred).
 */

enum class ModelFamily { Parakeet, Whisper }

data class CatalogArtifact(
    val name: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
)

enum class ModelInstallState { Missing, Current, UpdateAvailable }

data class CatalogEntry(
    val id: String,
    val family: ModelFamily,
    val displayName: String,
    val variantName: String,
    val languages: String,
    /** Completed speech segments are available as editable text (segment preview). */
    val segmentPreviewCapable: Boolean,
    /** Updates during active speech. No initial catalog model has true streaming. */
    val trueStreaming: Boolean,
    val recommended: Boolean,
    val license: String,
    val artifacts: List<CatalogArtifact>,
    /** File name in filesDir for a single-file Whisper model; null for asset/Parakeet. */
    val targetFileName: String? = null,
    val builtIn: Boolean = false,
    val vocabulary: ModelArtifact? = null,
) {
    val totalBytes: Long get() = artifacts.sumOf { it.bytes }
    val downloadable: Boolean get() = artifacts.isNotEmpty() && !builtIn

    fun installation(root: File, previous: List<CatalogEntry> = ModelCatalog.previousReleases): ModelInstallState {
        if (builtIn || matchesReceipt(root)) return ModelInstallState.Current
        val olderInstall = previous.any {
            it.id == id && it.family == family && it.targetFileName == targetFileName && it.matchesReceipt(root)
        }
        return if (olderInstall) ModelInstallState.UpdateAvailable else ModelInstallState.Missing
    }

    private fun matchesReceipt(root: File): Boolean = when (family) {
        ModelFamily.Parakeet -> parakeetStore(root).isReady()
        ModelFamily.Whisper -> WhisperStore(root, artifacts.single(), requireNotNull(targetFileName)).isReady()
    }

    internal fun parakeetStore(root: File) = ParakeetStore(root, artifacts.map {
        ModelArtifact(it.name, it.url, it.bytes, it.sha256)
    }, vocabulary)
}

object ModelCatalog {
    const val PARAKEET_ID = "parakeet-tdt-0.6b-v2-int8"
    const val WHISPER_BASE_ID = "whisper-base.en-q8_0"
    const val WHISPER_SMALL_ID = "whisper-small.en-q8_0"
    const val WHISPER_TINY_ID = "whisper-tiny.en-q8_0"

    /**
     * FUTO's declared download page is https://keyboard.futo.tech/voice-input-models?locale=en .
     * Each link redirects to dl.keyboard.futo.org; sizes below are the verified
     * Content-Length of the redirected object. The base checksum is the pre-existing
     * upstream catalog pin in Models.kt; the small checksum is recorded from the
     * verified local download receipt (.scratch/futo-opencl/records/receipt.json).
     * The tiny model is already bundled as an asset and never downloaded.
     */
    private const val FUTO_BASE = "https://keyboard.futo.org/"
    private val whisperBase = CatalogArtifact(
        name = "base_en_acft_q8_0.bin",
        url = FUTO_BASE + "voice-input-english-74.bin",
        bytes = 81781811L,
        sha256 = "e9b4b7b81b8a28769e8aa9962aa39bb9f21b622cf6a63982e93f065ed5caf1c8",
    )
    private val whisperSmall = CatalogArtifact(
        name = "small_en_acft_q8_0.bin",
        url = FUTO_BASE + "voice-input-english-244.bin",
        bytes = 264477561L,
        sha256 = "58fbe949992dafed917590d58bc12ca577b08b9957f0b3e0d7ee71b64bed3aa8",
    )
    private const val WHISPER_LICENSE =
        "OpenAI Whisper (MIT), ACFT fine-tune by FUTO (github.com/futo-org/whisper-acft), GGML q8_0 conversion."
    private const val PARAKEET_LICENSE =
        "NVIDIA Parakeet TDT 0.6B v2 (CC BY 4.0), ONNX int8 conversion by sherpa-onnx; Silero VAD (MIT)."

    // Retain the old entry here when publishing compatible replacement weights under the same id.
    val previousReleases: List<CatalogEntry> = emptyList()

    val entries: List<CatalogEntry> = listOf(
        CatalogEntry(
            id = PARAKEET_ID,
            family = ModelFamily.Parakeet,
            displayName = "Parakeet TDT 0.6B v2",
            variantName = "TDT 0.6B v2",
            languages = "English",
            segmentPreviewCapable = true,
            trueStreaming = false,
            recommended = true,
            license = PARAKEET_LICENSE,
            vocabulary = ParakeetStore.BPE,
            artifacts = ParakeetStore.PINNED.map {
                CatalogArtifact(it.name, it.url, it.bytes, it.sha256)
            },
        ),
        CatalogEntry(
            id = WHISPER_SMALL_ID,
            family = ModelFamily.Whisper,
            displayName = "Whisper small.en · English-244",
            variantName = "Small",
            languages = "English",
            segmentPreviewCapable = false,
            trueStreaming = false,
            recommended = false,
            license = WHISPER_LICENSE,
            artifacts = listOf(whisperSmall),
            targetFileName = whisperSmall.name,
        ),
        CatalogEntry(
            id = WHISPER_BASE_ID,
            family = ModelFamily.Whisper,
            displayName = "Whisper base.en · English-74",
            variantName = "Base",
            languages = "English",
            segmentPreviewCapable = false,
            trueStreaming = false,
            recommended = false,
            license = WHISPER_LICENSE,
            artifacts = listOf(whisperBase),
            targetFileName = whisperBase.name,
        ),
        CatalogEntry(
            id = WHISPER_TINY_ID,
            family = ModelFamily.Whisper,
            displayName = "Whisper tiny.en · English-39",
            variantName = "Tiny",
            languages = "English",
            segmentPreviewCapable = false,
            trueStreaming = false,
            recommended = false,
            license = WHISPER_LICENSE,
            artifacts = emptyList(),
            targetFileName = "tiny_en_acft_q8_0.bin.not.tflite",
            builtIn = true,
        ),
    )

    fun parakeetInstalled(root: File): Boolean =
        byId(PARAKEET_ID)!!.installation(root) != ModelInstallState.Missing

    fun byId(id: String?): CatalogEntry? = entries.firstOrNull { it.id == id }
    val recommended: CatalogEntry get() = entries.first { it.recommended }
}
