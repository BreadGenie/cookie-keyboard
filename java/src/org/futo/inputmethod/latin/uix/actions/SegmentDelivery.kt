package org.futo.inputmethod.latin.uix.actions

/** The recognized prefix accepted by this editor is independent of subsequent user edits. */
internal class SegmentDelivery(
    private val write: (String) -> Boolean,
    private val isFocused: () -> Boolean,
    /** Transient keyboard hide: pause without stopping; delivery resumes in the same editor. */
    private val isSuspended: () -> Boolean = { false }
) {
    private var accepted = ""
    private var stopped = false

    fun preview(fullTranscript: String) {
        if (isSuspended()) return
        if (stopped) return
        if (!isFocused()) { stopped = true; return }
        if (!fullTranscript.startsWith(accepted) || fullTranscript == accepted) return
        if (write(fullTranscript.substring(accepted.length))) accepted = fullTranscript
        else stopped = true
    }

    fun finish(fullTranscript: String): Boolean {
        if (isSuspended()) return false
        preview(fullTranscript)
        val complete = !stopped && accepted == fullTranscript
        stopped = true
        return complete
    }
}
