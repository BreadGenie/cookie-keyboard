package org.futo.inputmethod.latin.uix.actions

/** The recognized prefix accepted by this editor is independent of subsequent user edits. */
internal class SegmentDelivery(
    private val write: (String) -> Boolean,
    private val isFocused: () -> Boolean
) {
    private var accepted = ""
    private var stopped = false

    fun preview(fullTranscript: String) {
        if (stopped) return
        if (!isFocused()) { stopped = true; return }
        if (!fullTranscript.startsWith(accepted) || fullTranscript == accepted) return
        if (write(fullTranscript.substring(accepted.length))) accepted = fullTranscript
        else stopped = true
    }

    fun finish(fullTranscript: String): Boolean {
        preview(fullTranscript)
        val complete = !stopped && accepted == fullTranscript
        stopped = true
        return complete
    }
}
