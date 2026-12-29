package org.futo.voiceinput.shared.provisioning

import org.futo.voiceinput.shared.RecognitionEngine

/**
 * Pure policy for the model picker, kept free of Android so the safety rules
 * around first run, selection and deletion are unit-testable.
 */
object ModelPickerPolicy {
    /** The bundled tiny Whisper asset is a fallback, not a user-provisioned model. */
    fun isUserInstalled(id: String): Boolean = id != ModelCatalog.WHISPER_TINY_ID

    fun hasUserModel(installedIds: Set<String>): Boolean = installedIds.any(::isUserInstalled)

    /** First mic tap offers the one recommended model only when nothing was chosen. */
    enum class FirstRun { OfferRecommended, Normal }
    fun firstRun(installedIds: Set<String>): FirstRun =
        if (hasUserModel(installedIds)) FirstRun.Normal else FirstRun.OfferRecommended

    /** Deleting the active model must not silently leave dictation unusable. */
    enum class Deletion { Direct, ChooseReplacement, LastModelOpensSetup }
    fun deletion(activeId: String?, installedIds: Set<String>): Deletion {
        if (activeId == null || activeId !in installedIds) return Deletion.Direct
        val others = installedIds.filter { it != activeId && isUserInstalled(it) }
        return if (others.isEmpty()) Deletion.LastModelOpensSetup else Deletion.ChooseReplacement
    }

    /** Stable engine preference for a catalog id; unknown ids keep the saved engine. */
    fun engineFor(id: String?, fallback: RecognitionEngine = RecognitionEngine.Whisper): RecognitionEngine =
        when (id) {
            ModelCatalog.PARAKEET_ID -> RecognitionEngine.Parakeet
            ModelCatalog.COHERE_ID -> RecognitionEngine.CohereTranscribe
            else -> if (ModelCatalog.byId(id)?.family == ModelFamily.Whisper)
                RecognitionEngine.Whisper else fallback
        }

    /** A selection whose model disappeared falls back to the built-in asset. */
    fun resolveSelected(installedIds: Set<String>, selectedId: String?): String? =
        selectedId?.takeIf { it in installedIds } ?: ModelCatalog.WHISPER_TINY_ID

    /** Update never swaps the working model: it is a verified staged install with force. */
    fun isSafeUpdate(force: Boolean, verifiedBeforePublish: Boolean): Boolean =
        force && verifiedBeforePublish
}
