package org.futo.voiceinput.shared.sherpa

/** Content-free worker measurements. Memory is the kernel's own peak RSS for the process
 * lifetime. Never use Debug.getMemoryInfo here: it walks every mapped page of the model,
 * and STOP cannot return the text until these values are ready. */
internal class SherpaMetrics(private val now: () -> Long, private val peakRssKb: () -> Long) {
    var coldLoadMs = -1L; private set
    var windows = 0L; private set
    var decodeMs = 0L; private set
    fun <T> coldLoad(action: () -> T): T {
        val start = now()
        return action().also { coldLoadMs = now() - start }
    }
    var tailDecodeMs = 0L; private set
    var windowsDuringRecording = 0L; private set
    fun beginRecording() { windows = 0; decodeMs = 0; tailDecodeMs = 0; windowsDuringRecording = 0 }
    fun <T> window(duringRecording: Boolean = false, action: () -> T): T {
        val start = now()
        return action().also { windows++; decodeMs += now() - start
            if(duringRecording) windowsDuringRecording++ else tailDecodeMs += now() - start }
    }
    fun values() = longArrayOf(coldLoadMs, windows, decodeMs,
        runCatching(peakRssKb).getOrDefault(-1L), tailDecodeMs, windowsDuringRecording)
}

/** VmHWM from /proc/self/status, or -1 when the kernel does not report it. */
internal fun peakRssKb(status: Sequence<String>): Long =
    status.firstOrNull { it.startsWith("VmHWM:") }
        ?.removePrefix("VmHWM:")?.removeSuffix("kB")?.trim()?.toLongOrNull() ?: -1L

internal fun sherpaDiagnostic(op: Int, values: LongArray, kind: String = SherpaModels.PARAKEET,
                              threads: Int = SherpaThreads.DEFAULT): String {
    require(values.size == 6 && values[4] >= 0 && values[5] >= 0 && values[0] >= -1 && values[1] >= 0 && values[2] >= 0 && values[3] >= -1)
    val phase = if (op == SherpaSession.LOAD) "model_load" else {
        require(op == SherpaSession.STOP); "recording_decode"
    }
    return "phase=$phase engine=$kind cold_model_load_ms=${values[0]} windows=${values[1]} decode_ms=${values[2]} asr_peak_rss_kb=${values[3]} tail_decode_ms=${values[4]} windows_during_recording=${values[5]} threads=$threads backend=cpu"
}
