package org.futo.voiceinput.shared

import org.futo.voiceinput.shared.types.ModelInferenceCallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Segment preview follows recognizer capability, not an engine/model family name. */
class SegmentPreviewCapabilityTest {
    private open class Final : FinalRecognizer {
        override suspend fun preload() = Unit
        override suspend fun recognize(samples: FloatArray, callback: ModelInferenceCallback): String = ""
        override fun cancel(preserveFastResidency: Boolean) = Unit
    }

    private class Streaming : Final(), StreamingFinalRecognizer {
        override fun beginRecording(onPreview: (String) -> Unit) = Unit
        override fun feed(samples: FloatArray) = Unit
        override suspend fun finish(callback: ModelInferenceCallback): String = ""
    }

    @Test fun sharedSettingKeepsItsKeyAndStaysOffByDefault() {
        assertEquals("voice_segment_preview", SegmentPreviewSetting.KEY)
        assertFalse(SegmentPreviewSetting.DEFAULT_ENABLED)
    }

    @Test fun capabilityComesFromTheRecognizerInterface() {
        assertEquals(SegmentPreviewCapability.Unavailable, Final().segmentPreviewCapability())
        assertEquals(SegmentPreviewCapability.Available, Streaming().segmentPreviewCapability())
    }
}
