package org.futo.voiceinput.shared.sherpa

import org.junit.Assert.*
import org.junit.Test

class SherpaMetricsTest {
    @Test fun coldLoadAndRecordingCountersHaveSeparateLifetimes() {
        var time = 0L
        var peak = 100L
        val metrics = SherpaMetrics({ time }, { peak })
        metrics.coldLoad { time += 123 }
        metrics.beginRecording()
        metrics.window { time += 10; peak = 200 }
        metrics.window { time += 20 }
        assertArrayEquals(longArrayOf(123, 2, 30, 200, 30, 0), metrics.values())
        metrics.beginRecording()
        assertArrayEquals(longArrayOf(123, 0, 0, 200, 0, 0), metrics.values())
        assertEquals("phase=recording_decode engine=parakeet cold_model_load_ms=123 windows=0 decode_ms=0 asr_peak_rss_kb=200 tail_decode_ms=0 windows_during_recording=0 threads=4 backend=cpu",
            sherpaDiagnostic(SherpaSession.STOP, metrics.values()))
        assertTrue(sherpaDiagnostic(SherpaSession.LOAD, metrics.values()).startsWith("phase=model_load engine=parakeet"))
        assertTrue(sherpaDiagnostic(SherpaSession.STOP, metrics.values(), SherpaModels.COHERE)
            .startsWith("phase=recording_decode engine=" + org.futo.voiceinput.shared.RecognitionEngine.CohereTranscribe.preferenceValue + " "))
        assertTrue(sherpaDiagnostic(SherpaSession.STOP, metrics.values(), SherpaModels.COHERE, 6).contains(" threads=6 "))
    }
    @Test fun unavailableMemoryDoesNotFailRecognitionAndFailedWindowIsNotSuccessful() {
        var time = 0L
        val metrics = SherpaMetrics({ time }, { error("unavailable") })
        metrics.coldLoad { time += 7 }
        try { metrics.window { error("decode failed") }; fail() } catch (_: IllegalStateException) { }
        assertArrayEquals(longArrayOf(7, 0, 0, -1, 0, 0), metrics.values())
    }
    @Test fun decodingNeverReadsMemory() {
        var reads = 0
        val metrics = SherpaMetrics({ 0 }, { reads++; 1 })
        metrics.coldLoad { }
        metrics.beginRecording()
        repeat(3) { metrics.window(true) { } }
        assertEquals(0, reads)
        assertEquals(1L, metrics.values()[3])
    }
    @Test fun peakRssComesFromTheKernelStatus() {
        assertEquals(1183672L, peakRssKb(sequenceOf("VmPeak:\t 9000000 kB", "VmHWM:\t 1183672 kB", "VmRSS:\t 1000 kB")))
        assertEquals(-1L, peakRssKb(sequenceOf("Name:\tasr")))
    }
    @Test fun incrementalAndTailCountersAreSeparateAndRowsIdentifyCpu() {
        var now = 0L
        val metrics = SherpaMetrics({ now }, { -1 })
        metrics.beginRecording()
        metrics.window(true) { now += 13 }
        metrics.window(false) { now += 7 }
        assertEquals(1L, metrics.windowsDuringRecording)
        assertEquals(7L, metrics.tailDecodeMs)
        assertEquals(20L, metrics.decodeMs)
        val row = sherpaDiagnostic(SherpaSession.STOP, metrics.values())
        assertTrue(row.contains("backend=cpu"))
        assertFalse(row.contains("backend_requested=fast"))
        assertTrue(row.contains("tail_decode_ms=7 windows_during_recording=1"))
    }

}
