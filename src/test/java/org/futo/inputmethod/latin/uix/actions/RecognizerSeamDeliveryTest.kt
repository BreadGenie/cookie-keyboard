package org.futo.inputmethod.latin.uix.actions

import kotlinx.coroutines.*
import org.futo.voiceinput.shared.FinalRecognizer
import org.futo.voiceinput.shared.types.*
import org.junit.Assert.*
import org.junit.Test

class RecognizerSeamDeliveryTest {
    private val callback = object : ModelInferenceCallback {
        override fun updateStatus(state: InferenceState) = Unit
        override fun languageDetected(language: Language) = Unit
        override fun partialResult(string: String) = Unit
    }
    private class FakeEngine(private val decode: suspend () -> String) : FinalRecognizer {
        var cancelled = false
        override suspend fun preload() = Unit
        override suspend fun recognize(samples: FloatArray, callback: ModelInferenceCallback) = decode()
        override fun cancel(preserveFastResidency: Boolean) { cancelled = true }
    }
    private class Delivery {
        val inserts = mutableListOf<String>()
        val completions = mutableListOf<Pair<String, Boolean>>()
        val target = VoiceResultDelivery(
            previewEnabled = false,
            supportsSegmentPreview = false,
            isFocused = { true },
            write = { inserts.add(it) },
            completed = { transcript, inserted -> completions.add(transcript to inserted) }
        )
    }

    @Test fun missingEngineKeyDefersToVerifiedModelReadiness() {
        val setting = org.futo.inputmethod.latin.uix.VOICE_INPUT_ENGINE
        assertEquals("voice_input_engine", setting.key.name)
        assertEquals("", setting.default)
        assertEquals(org.futo.voiceinput.shared.RecognitionEngine.Whisper,
            org.futo.voiceinput.shared.RecognitionEngine.fromPreference(setting.default, false))
        assertEquals(org.futo.voiceinput.shared.RecognitionEngine.Parakeet,
            org.futo.voiceinput.shared.RecognitionEngine.fromPreference(setting.default, true))
    }

    @Test fun milestoneOneDeliveryDefaultsAreFinalOnlyAndSilenceOptIn() {
        val segmentPreview = org.futo.inputmethod.latin.uix.SEGMENT_PREVIEW
        assertEquals(org.futo.voiceinput.shared.SegmentPreviewSetting.KEY, segmentPreview.key.name)
        assertEquals(org.futo.voiceinput.shared.SegmentPreviewSetting.DEFAULT_ENABLED, segmentPreview.default)
        assertFalse(segmentPreview.default)

        val stopOnSilence = org.futo.inputmethod.latin.uix.USE_VAD_AUTOSTOP
        assertEquals("use_vad_autostop", stopOnSilence.key.name)
        assertFalse(stopOnSilence.default)

        assertFalse(org.futo.voiceinput.shared.SilenceStopPolicy.shouldFinalize(
            stopOnSilence.default, org.futo.voiceinput.shared.DictationTrigger.TapToToggle, 500))
    }

    @Test fun fakeFinalReachesExistingDeliveryExactlyOnce() = runBlocking {
        val delivery = Delivery()
        val engine = FakeEngine { "final" }
        val text = engine.recognize(floatArrayOf(), callback)
        delivery.target.deliver(text)
        delivery.target.deliver(text)
        assertEquals(listOf("final"), delivery.inserts)
        assertEquals(listOf("final" to true), delivery.completions)
    }

    @Test fun cancellationRejectsEvenANonCooperativeLateDecode() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val engine = FakeEngine {
            entered.complete(Unit)
            // Simulate a blocking worker that returns text even after cancellation.
            try { withContext(NonCancellable) { finish.await() } }
            catch (_: CancellationException) { }
            "late"
        }
        val delivery = Delivery()
        val job = launch { delivery.target.deliver(engine.recognize(floatArrayOf(), callback)) }
        entered.await()
        delivery.target.invalidate()
        engine.cancel()
        job.cancel()
        finish.complete(Unit)
        job.join()
        assertTrue(engine.cancelled)
        assertTrue(delivery.inserts.isEmpty())
        assertTrue(delivery.completions.isEmpty())
    }

    @Test fun blankFakeFinalDoesNotInsert() = runBlocking {
        val delivery = Delivery()
        delivery.target.deliver(FakeEngine { " \n\t" }.recognize(floatArrayOf(), callback))
        assertTrue(delivery.inserts.isEmpty())
        assertEquals(listOf(" \n\t" to true), delivery.completions)
    }

    @Test fun queuedCallbackFromCancelledSessionCannotAffectNewSession() = runBlocking {
        val queuedMainCallbacks = ArrayDeque<() -> Unit>()
        val oldSession = Delivery()
        val oldTranscript = FakeEngine { "old" }.recognize(floatArrayOf(), callback)
        queuedMainCallbacks.addLast { oldSession.target.deliver(oldTranscript) }

        oldSession.target.invalidate()
        val newSession = Delivery()
        val newTranscript = FakeEngine { "new" }.recognize(floatArrayOf(), callback)
        newSession.target.deliver(newTranscript)
        queuedMainCallbacks.removeFirst().invoke()

        assertTrue(oldSession.inserts.isEmpty())
        assertTrue(oldSession.completions.isEmpty())
        assertEquals(listOf("new"), newSession.inserts)
        assertEquals(listOf("new" to true), newSession.completions)
    }
}
