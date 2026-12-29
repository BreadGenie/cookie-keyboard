package org.futo.voiceinput.shared.sherpa

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Opt-in: runs the real engine code and models on the host. Skipped unless COOKIE_SHERPA_MODELS
 * names a directory with `parakeet` and `cohere_transcribe` model folders and LD_LIBRARY_PATH
 * holds a host build of the pinned sherpa-onnx JNI library. See tools/sherpa/README.md.
 */
class SherpaRealModelTest {
    private val models = System.getenv("COOKIE_SHERPA_MODELS")?.let(::File)
    private val clips = System.getenv("COOKIE_SHERPA_CLIPS").orEmpty().split(':').filter { it.isNotEmpty() }.map(::File)

    /** 16 kHz mono PCM16 or float32 WAV. */
    private fun wav(file: File): FloatArray {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var position = 12; var format = 0; var bits = 0
        while (true) {
            val id = b.getInt(position); val size = b.getInt(position + 4); val body = position + 8
            if (id == 0x20746d66) {
                format = b.getShort(body).toInt(); bits = b.getShort(body + 14).toInt()
                check(b.getShort(body + 2).toInt() == 1 && b.getInt(body + 4) == 16000)
            }
            if (id == 0x61746164) return if (format == 3 && bits == 32) FloatArray(size / 4) { b.getFloat(body + it * 4).coerceIn(-1f, 1f) }
                else FloatArray(size / 2) { b.getShort(body + it * 2) / 32768f }
            position = body + size + (size and 1)
        }
    }

    private fun run(kind: String) {
        assumeTrue(models != null && clips.isNotEmpty())
        val metrics = SherpaMetrics({ System.nanoTime() / 1_000_000 }, { -1 })
        val engine = metrics.coldLoad { SherpaModels.load(kind, File(models, kind), metrics) } as SherpaStreamingEngine
        fun transcribe(label: String, audio: FloatArray): String {
            engine.setHotwords(""); engine.begin()
            for (start in audio.indices step SherpaSession.CHUNK)
                engine.feed(audio.copyOfRange(start, minOf(start + SherpaSession.CHUNK, audio.size)))
            val text = engine.finish()
            println("REAL $kind $label audio_ms=${audio.size / 16} ${sherpaDiagnostic(SherpaSession.STOP, metrics.values(), kind)}\nTEXT $text")
            return text
        }
        try {
            val audio = clips.map(::wav)
            clips.zip(audio).forEach { (file, pcm) -> assertTrue(transcribe(file.name, pcm).isNotBlank()) }
            // Clips joined without pauses, twice over, force cuts inside continuous speech.
            val joined = audio.reduce { a, b -> a + b }
            transcribe("joined", joined + joined)
            assertEquals("", transcribe("silence", FloatArray(5 * 16000)))
            val random = kotlin.random.Random(1)
            assertFalse(transcribe("noise", FloatArray(5 * 16000) { random.nextFloat() * 0.1f - 0.05f }).contains("<|"))
        } finally { engine.close() }
    }

    @Test fun parakeet() = run(SherpaModels.PARAKEET)
    @Test fun cohere() = run(SherpaModels.COHERE)
}
