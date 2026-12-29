package org.futo.inputmethod.latin.uix

import android.content.Context
import org.futo.inputmethod.latin.R
import java.io.File
import java.util.Locale
import org.futo.voiceinput.shared.BUILTIN_ENGLISH_MODEL
import org.futo.voiceinput.shared.RecognitionEngine
import org.futo.voiceinput.shared.provisioning.CatalogEntry
import org.futo.voiceinput.shared.provisioning.CatalogInstallCoordinator
import org.futo.voiceinput.shared.provisioning.ModelCatalog
import org.futo.voiceinput.shared.provisioning.ModelPickerPolicy
import org.futo.voiceinput.shared.types.ModelFileFile
import org.futo.voiceinput.shared.types.ModelLoader

/**
 * Host-side bridge between the curated picker, the saved engine/model preferences
 * and the loader consumed by dictation. Existing imported voice files and engine
 * choices keep working when no curated model was selected.
 */
object ModelSelection {
    const val LEGACY_IMPORTED_ID = "imported"

    fun coordinator(context: Context): CatalogInstallCoordinator =
        CatalogInstallCoordinator.get(context.applicationContext)

    /** Ids currently usable for dictation, including preserved legacy imports. */
    fun installedIds(context: Context, locale: Locale, catalogIds: Set<String> = coordinator(context).installedIds()): Set<String> {
        val ids = catalogIds.toMutableSet()
        val name = context.getSettingBlocking(FileKind.VoiceInput.preferenceKeyFor(locale.toString()), "")
        if (name.isNotBlank() && File(context.getExternalFilesDir(null), name).isFile)
            ids += LEGACY_IMPORTED_ID
        return ids
    }

    fun effectiveEngine(context: Context, parakeetReady: Boolean = ModelCatalog.parakeetInstalled(context.filesDir)): RecognitionEngine =
        RecognitionEngine.fromPreference(
            context.getSettingBlocking(VOICE_INPUT_ENGINE),
            android.os.Build.VERSION.SDK_INT >= 27 && parakeetReady
        )

    /** Selected id only while it is still verified installed. */
    fun selectedId(context: Context, installed: Set<String>): String? {
        val saved = context.getSettingBlocking(VOICE_INPUT_MODEL_ID).takeIf { it.isNotBlank() }
        saved?.takeIf { it in installed }?.let { return it }
        return when (effectiveEngine(context, ModelCatalog.PARAKEET_ID in installed)) {
            RecognitionEngine.Parakeet -> ModelCatalog.PARAKEET_ID.takeIf { it in installed }
            RecognitionEngine.CohereTranscribe -> ModelCatalog.COHERE_ID.takeIf { it in installed }
            RecognitionEngine.Whisper -> if (LEGACY_IMPORTED_ID in installed) LEGACY_IMPORTED_ID
                    else ModelCatalog.WHISPER_TINY_ID
        }
    }

    /** Apply a picker selection: one engine id and, for file-backed Whisper, one file name. */
    fun apply(context: Context, entry: CatalogEntry) {
        val engine = ModelPickerPolicy.engineFor(entry.id)
        context.setSettingBlocking(VOICE_INPUT_ENGINE.key, engine.preferenceValue)
        context.setSettingBlocking(VOICE_INPUT_MODEL_ID.key, entry.id)
        context.setSettingBlocking(VOICE_INPUT_MODEL_FILE.key, entry.targetFileName ?: "")
    }

    /** Keep a legacy import selected without changing its file or engine. */
    fun applyLegacy(context: Context) {
        context.setSettingBlocking(VOICE_INPUT_ENGINE.key, RecognitionEngine.Whisper.preferenceValue)
        context.setSettingBlocking(VOICE_INPUT_MODEL_ID.key, LEGACY_IMPORTED_ID)
        context.setSettingBlocking(VOICE_INPUT_MODEL_FILE.key, "")
    }

    /** Loader for the active Whisper path; sherpa engines get a non-null placeholder. */
    fun resolveModel(context: Context, locales: List<Locale>, engine: RecognitionEngine): ModelLoader? {
        val locale = locales.firstOrNull() ?: Locale.ROOT
        if (engine != RecognitionEngine.Whisper) {
            return ResourceHelper.tryFindingVoiceInputModelForLocale(context, locale)
                ?: BUILTIN_ENGLISH_MODEL
        }
        val file = context.getSettingBlocking(VOICE_INPUT_MODEL_FILE)
        if (file == ModelCatalog.byId(ModelCatalog.WHISPER_TINY_ID)!!.targetFileName)
            return BUILTIN_ENGLISH_MODEL
        if (file.isNotBlank()) {
            val installed = coordinator(context).installedIds()
            val fileBacked = ModelCatalog.entries.firstOrNull {
                it.targetFileName == file && it.artifacts.size == 1 && it.id in installed
            }
            if (fileBacked != null) {
                val candidate = File(context.filesDir, file)
                return ModelFileFile(R.string.settings_external_model_name, candidate)
            }
        }
        return ResourceHelper.tryFindingVoiceInputModelForActiveLocales(context, locales)
    }

    fun needsFirstRun(context: Context, locale: Locale): Boolean {
        // An explicit choice (including the included model) suppresses the prompt.
        if (context.getSettingBlocking(VOICE_INPUT_MODEL_ID).isNotBlank()) return false
        return ModelPickerPolicy.firstRun(installedIds(context, locale)) ==
            ModelPickerPolicy.FirstRun.OfferRecommended
    }
}
