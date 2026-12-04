package org.futo.inputmethod.latin.uix.actions

/** Tracks the stable, append-only transcript from completed speech segments. */
internal class SegmentTranscriptTracker {
    private var delivered = ""
    val deliveredText: String get() = delivered

    fun advance(fullTranscript: String): String {
        if (!fullTranscript.startsWith(delivered)) return ""
        val segment = fullTranscript.substring(delivered.length)
        delivered = fullTranscript
        return segment
    }
}

/**
 * Editor side of segment preview. Segments are committed as editable text at
 * the current cursor: normal typing neither pauses the mic nor revokes them,
 * and later speech follows the cursor the user left behind.
 */
internal class SegmentDelivery(
    private val write: (String) -> Boolean,
    private val isFocused: () -> Boolean = { true }
) {
    private val tracker = SegmentTranscriptTracker()
    private var cancelled = false
    private var finished = false
    val deliveredText: String get() = tracker.deliveredText

    fun preview(fullTranscript: String) {
        if (cancelled || finished) return
        if (!isFocused()) { cancelled = true; return }
        val segment = tracker.advance(fullTranscript)
        if (segment.isNotEmpty() && !write(segment)) cancelled = true
    }

    /** Stop adds only the speech beyond segments already delivered. */
    fun finish(fullTranscript: String) {
        if (cancelled || finished) return
        finished = true
        if (!isFocused()) { cancelled = true; return }
        val tail = tracker.advance(fullTranscript)
        if (tail.isNotEmpty() && !write(tail)) cancelled = true
    }

    /** Cancel leaves delivered segments and user edits in the editor. */
    fun cancel() { cancelled = true }
}
