package org.futo.voiceinput.shared.provisioning

import android.content.Context
import org.futo.voiceinput.shared.FinalRecognizer
import org.futo.voiceinput.shared.ggml.InvalidModelException
import org.futo.voiceinput.shared.sherpa.SherpaFinalRecognizer
import org.futo.voiceinput.shared.sherpa.SherpaModels
import org.futo.voiceinput.shared.types.ModelInferenceCallback

/** A deleted/unpublished model never substitutes Whisper, even with a warm worker. */
class ProvisionedSherpaRecognizer private constructor(context: Context, private val entryId: String, kind: String, threads: Int,
                                                      glossary: () -> List<String>) : org.futo.voiceinput.shared.StreamingFinalRecognizer {
    companion object {
        fun parakeet(context: Context, threads: Int, glossary: () -> List<String>) =
            ProvisionedSherpaRecognizer(context, ModelCatalog.PARAKEET_ID, SherpaModels.PARAKEET, threads, glossary)
        /** Cohere Transcribe cannot take hotwords, so it gets no personal dictionary. */
        fun cohere(context: Context, threads: Int) =
            ProvisionedSherpaRecognizer(context, ModelCatalog.COHERE_ID, SherpaModels.COHERE, threads) { emptyList() }
    }
    private val filesDir = context.filesDir
    private val delegate = SherpaFinalRecognizer(context,
        ModelCatalog.byId(entryId)!!.sherpaStore(filesDir).directory, kind, glossary, threads)
    private fun installed() = ModelCatalog.installed(filesDir, entryId)
    override fun beginRecording(onPreview: (String) -> Unit) = delegate.beginRecording(onPreview)
    override fun feed(samples: FloatArray) = delegate.feed(samples)
    override suspend fun finish(callback: ModelInferenceCallback): String {
        if(!installed()) throw InvalidModelException()
        return delegate.finish(callback)
    }
    override suspend fun preload() {
        if(!installed()) throw InvalidModelException()
        delegate.preload()
    }
    override suspend fun recognize(samples: FloatArray, callback: ModelInferenceCallback): String {
        if(!installed()) throw InvalidModelException()
        return delegate.recognize(samples, callback)
    }
    override fun cancel(preserveFastResidency: Boolean) = delegate.cancel(preserveFastResidency)
}
