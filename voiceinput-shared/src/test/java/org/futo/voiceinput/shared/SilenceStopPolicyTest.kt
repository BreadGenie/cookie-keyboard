package org.futo.voiceinput.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stop-on-silence is opt-in, tap-only, and exactly 15 continuous seconds. */
class SilenceStopPolicyTest {
    @Test
    fun thresholdIsFifteenSecondsOfVadFrames() {
        assertEquals(30L, SilenceStopPolicy.VAD_FRAME_MS)
        assertEquals(15_000L, SilenceStopPolicy.SILENCE_MS)
        assertEquals(500, SilenceStopPolicy.REQUIRED_SILENT_FRAMES)
    }

    @Test
    fun disabledNeverFinalizes() {
        assertFalse(SilenceStopPolicy.shouldFinalize(false, DictationTrigger.TapToToggle, 500))
        assertFalse(SilenceStopPolicy.shouldFinalize(false, DictationTrigger.TapToToggle, 5000))
    }

    @Test
    fun holdToTalkNeverFinalizesOnSilence() {
        assertTrue(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.TapToToggle, 500))
        assertFalse(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.HoldToTalk, 500))
        assertFalse(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.HoldToTalk, 5000))
    }

    @Test
    fun tapToToggleFinalizesOnlyAtFifteenContinuousSeconds() {
        assertFalse(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.TapToToggle, 499))
        assertTrue(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.TapToToggle, 500))
        assertTrue(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.TapToToggle, 501))
    }

    @Test
    fun shorterSilencesDoNotAccumulateAcrossSpeech() {
        // A VAD speech frame resets the counter to zero in AudioRecognizer, so a
        // policy call with a small count after a pause must not finalize.
        repeat(4) { count ->
            assertFalse(SilenceStopPolicy.shouldFinalize(true, DictationTrigger.TapToToggle, count * 100))
        }
    }
}
