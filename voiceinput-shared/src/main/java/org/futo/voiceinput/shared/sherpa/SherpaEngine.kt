package org.futo.voiceinput.shared.sherpa

import com.k2fsa.sherpa.onnx.*
import java.io.File

/** CPU threads for the model itself; voice activity detection always uses one. */
object SherpaThreads {
    const val DEFAULT = 4
    val OPTIONS = listOf(2, 3, 4, 5, 6, 8)
    /** A saved value from another build never reaches native code. */
    fun fromPreference(value: Int): Int = if (value in OPTIONS) value else DEFAULT
    internal fun validate(value: Int): Int { require(value in OPTIONS); return value }
}

/** Only this factory knows model-specific configuration. Called exclusively in :asr. */
internal interface SherpaEngine {
    fun setHotwords(hotwords: String) { require(hotwords.isEmpty()) }
    fun decode(samples: FloatArray): String
    fun close()
}
internal interface SherpaStreamingEngine : SherpaEngine {
    fun begin()
    fun feed(samples: FloatArray): String?
    fun finish(): String
}
internal object SherpaModels {
    const val PARAKEET = "parakeet"
    const val COHERE = "cohere_transcribe"
    fun files(kind: String, directory: File): List<File> {
        val names = when (kind) {
            PARAKEET -> listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "silero_vad.onnx", "bpe.vocab")
            COHERE -> listOf("cohere-encoder.int8.onnx", "cohere-decoder.int8.onnx", "tokens.txt", "silero_vad.onnx")
            else -> throw IllegalArgumentException("Unknown model kind")
        }
        return names.map { File(directory, it).also { f -> require(f.isFile && f.length() > 0) } }
    }
    fun load(kind: String, directory: File, metrics: SherpaMetrics, threads: Int = SherpaThreads.DEFAULT): SherpaEngine {
        files(kind, directory)
        val recognizer = OfflineRecognizer(config = config(kind, directory, threads))
        return engine(kind, recognizer, directory, metrics)
    }
    fun config(kind: String, directory: File, threads: Int = SherpaThreads.DEFAULT): OfflineRecognizerConfig {
        SherpaThreads.validate(threads)
        return if (kind == COHERE) cohereConfig(directory, threads) else parakeetConfig(directory, threads)
    }
    /** The runtime supports greedy search only, sets its own 128-bin features, and needs an explicit language. */
    private fun cohereConfig(directory: File, threads: Int): OfflineRecognizerConfig {
        val (encoder, decoder, tokens) = files(COHERE, directory)
        return OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                cohereTranscribe = OfflineCohereTranscribeModelConfig(
                    encoder = encoder.path, decoder = decoder.path, language = "en"),
                tokens = tokens.path, numThreads = threads, debug = false, provider = "cpu"),
            decodingMethod = "greedy_search")
    }
    private fun parakeetConfig(directory: File, threads: Int): OfflineRecognizerConfig {
        val (encoder, decoder, joiner, tokens) = files(PARAKEET, directory)
        return OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(encoder = encoder.path, decoder = decoder.path, joiner = joiner.path),
                modelingUnit = "bpe", bpeVocab = File(directory, "bpe.vocab").path,
                tokens = tokens.path, numThreads = threads, debug = false, provider = "cpu", modelType = "nemo_transducer"),
            decodingMethod = "modified_beam_search", maxActivePaths = 4, hotwordsScore = 2.0f, hotwordsFile = "")
    }
    private fun engine(kind: String, recognizer: OfflineRecognizer, directory: File, metrics: SherpaMetrics): SherpaEngine {
        return object : SherpaStreamingEngine {
            private var hotwords = ""
            override fun setHotwords(hotwords: String) {
                check(recording == null)
                // Cohere has no hotword support; its recognizer always sends an empty list.
                require(kind == PARAKEET || hotwords.isEmpty())
                this.hotwords = SherpaHotwords.validate(hotwords)
            }
            private var vad: Vad? = null
            private var recording: SherpaIncremental? = null
            override fun begin() {
                check(recording == null)
                metrics.beginRecording()
                vad = Vad(config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = File(directory, "silero_vad.onnx").path,
                        threshold = 0.5f, minSilenceDuration = 0.5f,
                        minSpeechDuration = 0.25f, windowSize = 512,
                        maxSpeechDuration = 20f),
                    sampleRate = 16000, numThreads = 1, provider = "cpu", debug = false))
                recording = SherpaIncremental({ checkNotNull(vad).compute(it) },
                    { pcm, during -> metrics.window(during) { decodeWindow(pcm) } },
                    timestamps = kind == PARAKEET)
            }
            override fun feed(samples: FloatArray): String? = checkNotNull(recording).feed(samples)
            override fun finish(): String {
                try { return checkNotNull(recording).finish() }
                finally { recording = null; vad?.release(); vad = null }
            }
            override fun decode(samples: FloatArray): String {
                begin(); feed(samples); return finish()
            }

            private fun decodeWindow(samples: FloatArray): SherpaTokens {
                check(samples.size <= SHERPA_WINDOW_SAMPLES + 2 * SHERPA_CONTEXT_SAMPLES)
                return decodeSherpaTokenStream(hotwords,
                    { hints -> if(hints.isEmpty()) recognizer.createStream() else recognizer.createStream(hints) },
                    { stream ->
                        stream.acceptWaveform(samples, 16000)
                        recognizer.decode(stream)
                        recognizer.getResult(stream).let { SherpaTokens(it.tokens, it.timestamps, it.text) }
                    }, { stream -> stream.release() })
            }
            override fun close() { recording?.clear(); vad?.release(); recognizer.release() }
        }
    }
}
