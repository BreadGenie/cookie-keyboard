package org.futo.inputmethod.latin.uix.actions

/** One editor and one effective delivery mode for the lifetime of a dictation session. */
internal class VoiceResultDelivery(
    previewEnabled: Boolean,
    supportsSegmentPreview: Boolean,
    private val isFocused: () -> Boolean,
    private val write: (String) -> Boolean,
    private val completed: (transcript: String, fullyInserted: Boolean) -> Unit,
    /** Transient keyboard hide: neither preview nor final delivery consumes the session. */
    private val isSuspended: () -> Boolean = { false }
) {
    private val segments = if (previewEnabled && supportsSegmentPreview)
        SegmentDelivery(write, isFocused, isSuspended) else null

    private enum class State { Pending, Cancelled, Completed }
    private var state = State.Pending

    @Synchronized fun invalidate() {
        if (state == State.Pending) state = State.Cancelled
    }

    @Synchronized private fun claim(): Boolean {
        if (state != State.Pending) return false
        state = State.Completed
        return true
    }

    /** Recognition callbacks and editor effects run on the main thread. */
    fun preview(transcript: String) {
        if (isSuspended()) return
        if (synchronized(this) { state == State.Pending }) segments?.preview(transcript)
    }

    fun deliver(transcript: String) {
        // While suspended the caller retains the final transcript and retries
        // on resume; claiming here would discard it.
        if (isSuspended()) return
        if (!claim()) return
        if (!isFocused()) return
        val inserted = transcript.isBlank() || (segments?.finish(transcript) ?: write(transcript))
        completed(transcript, inserted)
    }
}

/** Only the double failure needs to retain a transcript for manual recovery. */
internal sealed interface TranscriptOutcome {
    data object Inserted : TranscriptOutcome
    data object InsertedWithoutHistory : TranscriptOutcome
    data object OpenHistory : TranscriptOutcome
    data class CopyTranscript(val text: String) : TranscriptOutcome

    companion object {
        fun record(text: String, inserted: Boolean, save: (String) -> Boolean): TranscriptOutcome {
            val saved = save(text)
            return when {
                inserted && saved -> Inserted
                inserted -> InsertedWithoutHistory
                saved -> OpenHistory
                else -> CopyTranscript(text)
            }
        }
    }
}
