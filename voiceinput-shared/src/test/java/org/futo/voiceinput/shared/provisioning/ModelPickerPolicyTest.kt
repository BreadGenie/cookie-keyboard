package org.futo.voiceinput.shared.provisioning

import org.futo.voiceinput.shared.RecognitionEngine
import org.junit.Assert.*
import org.junit.Test

class ModelPickerPolicyTest {
    @Test fun bundledAssetIsNotAUserModelAndFirstRunOffersRecommendation() {
        assertFalse(ModelPickerPolicy.isUserInstalled(ModelCatalog.WHISPER_TINY_ID))
        assertTrue(ModelPickerPolicy.isUserInstalled(ModelCatalog.PARAKEET_ID))
        assertEquals(ModelPickerPolicy.FirstRun.OfferRecommended,
            ModelPickerPolicy.firstRun(setOf(ModelCatalog.WHISPER_TINY_ID)))
        assertEquals(ModelPickerPolicy.FirstRun.Normal,
            ModelPickerPolicy.firstRun(setOf(ModelCatalog.WHISPER_TINY_ID, ModelCatalog.WHISPER_BASE_ID)))
    }

    @Test fun deletingLastModelOpensSetupAndDeletingActiveOffersReplacement() {
        assertEquals(ModelPickerPolicy.Deletion.Direct,
            ModelPickerPolicy.deletion(null, setOf(ModelCatalog.PARAKEET_ID)))
        assertEquals(ModelPickerPolicy.Deletion.LastModelOpensSetup,
            ModelPickerPolicy.deletion(ModelCatalog.PARAKEET_ID, setOf(ModelCatalog.PARAKEET_ID)))
        assertEquals(ModelPickerPolicy.Deletion.ChooseReplacement,
            ModelPickerPolicy.deletion(ModelCatalog.PARAKEET_ID,
                setOf(ModelCatalog.PARAKEET_ID, ModelCatalog.WHISPER_BASE_ID)))
        assertEquals(ModelPickerPolicy.Deletion.Direct,
            ModelPickerPolicy.deletion(ModelCatalog.WHISPER_BASE_ID, setOf(ModelCatalog.PARAKEET_ID)))
    }

    @Test fun selectionMapsToStableEngineAndUninstalledSelectionFallsBackToAsset() {
        assertEquals(RecognitionEngine.Parakeet,
            ModelPickerPolicy.engineFor(ModelCatalog.PARAKEET_ID))
        assertEquals(RecognitionEngine.CohereTranscribe,
            ModelPickerPolicy.engineFor(ModelCatalog.COHERE_ID))
        assertEquals(RecognitionEngine.Whisper,
            ModelPickerPolicy.engineFor(ModelCatalog.WHISPER_SMALL_ID))
        assertEquals(RecognitionEngine.Whisper,
            ModelPickerPolicy.engineFor(null))
        assertEquals(ModelCatalog.WHISPER_TINY_ID,
            ModelPickerPolicy.resolveSelected(setOf(ModelCatalog.WHISPER_TINY_ID), "deleted-id"))
        assertEquals(ModelCatalog.PARAKEET_ID,
            ModelPickerPolicy.resolveSelected(setOf(ModelCatalog.PARAKEET_ID), ModelCatalog.PARAKEET_ID))
    }

    @Test fun updateIsSafeOnlyWhenForcedAndVerifiedBeforePublish() {
        assertFalse(ModelPickerPolicy.isSafeUpdate(false, true))
        assertFalse(ModelPickerPolicy.isSafeUpdate(true, false))
        assertTrue(ModelPickerPolicy.isSafeUpdate(true, true))
    }
}
