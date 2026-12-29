package org.futo.inputmethod.latin.uix.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dedup, focus/cancel, and final-tail rules for editable segment delivery. */
class SegmentPreviewDeliveryTest {
    private class Editor(supportsSegmentPreview: Boolean = true) {
        var text = "Draft: "
        private var cursor = text.length
        var focused = true
        var rejectWrites = false
        val writes = mutableListOf<String>()

        val attempts = mutableListOf<String>()
        val completions = mutableListOf<Pair<String, Boolean>>()
        val delivery = VoiceResultDelivery(
            previewEnabled = true,
            supportsSegmentPreview = supportsSegmentPreview,
            isFocused = { focused },
            write = ::write,
            completed = { transcript, inserted -> completions.add(transcript to inserted) }
        )

        private fun write(value: String): Boolean {
            attempts.add(value)
            if (rejectWrites) return false
            type(value)
            writes.add(value)
            return true
        }

        fun type(typed: String) {
            text = text.substring(0, cursor) + typed + text.substring(cursor)
            cursor += typed.length
        }
    }

    @Test fun eachSegmentIsDeliveredOnceAtTheCurrentCursor() {
        val editor = Editor()
        editor.delivery.preview("Hello")
        editor.type(" and")
        editor.delivery.preview("Hello world")
        editor.delivery.preview("Hello world again")
        editor.delivery.preview("Hello world again") // repeated cumulative transcript

        assertEquals(listOf("Hello", " world", " again"), editor.writes)
        assertEquals("Draft: Hello and world again", editor.text)
    }

    @Test fun stopAddsOnlyTheRemainingSpeech() {
        val editor = Editor()
        editor.delivery.preview("one")
        editor.delivery.preview("one two")
        editor.delivery.deliver("one two three")
        editor.delivery.deliver("one two three") // late duplicate final

        assertEquals(listOf("one", " two", " three"), editor.writes)
        assertEquals("Draft: one two three", editor.text)
        assertEquals(listOf("one two three" to true), editor.completions)
    }

    @Test fun overlappingBoundaryIsNotDeliveredTwice() {
        val editor = Editor()
        editor.delivery.preview("alpha beta")
        editor.delivery.preview("alpha beta")
        editor.delivery.preview("alpha beta gamma")
        editor.delivery.deliver("alpha beta gamma delta")

        assertEquals(listOf("alpha beta", " gamma", " delta"), editor.writes)
        assertEquals("Draft: alpha beta gamma delta", editor.text)
    }

    @Test fun staleOrRevisedPreviewDoesNotAppendDuplicates() {
        val editor = Editor()
        editor.delivery.preview("alpha beta")
        editor.delivery.preview("alpha")
        editor.delivery.preview("alpha revised")
        editor.delivery.deliver("alpha beta gamma")

        assertEquals(listOf("alpha beta", " gamma"), editor.writes)
    }

    @Test fun cancelKeepsDeliveredSegmentsAndUserEdits() {
        val editor = Editor()
        editor.delivery.preview("first segment")
        editor.type(" edited")
        editor.delivery.invalidate()
        editor.delivery.preview("first segment second segment")
        editor.delivery.deliver("first segment second segment")

        assertEquals(listOf("first segment"), editor.writes)
        assertEquals("Draft: first segment edited", editor.text)
        assertTrue(editor.completions.isEmpty())
    }

    @Test fun focusLossRejectsPendingSpeechWithoutRevokingCommittedText() {
        val editor = Editor()
        editor.delivery.preview("first")
        editor.focused = false
        editor.delivery.preview("first second")
        editor.delivery.deliver("first second")

        assertEquals(listOf("first"), editor.writes)
        assertEquals("Draft: first", editor.text)
        assertTrue(editor.completions.isEmpty())
    }

    @Test fun failedSegmentStopsLaterWritesAndReportsIncompleteDelivery() {
        val editor = Editor()
        editor.delivery.preview("first")
        editor.rejectWrites = true
        editor.delivery.preview("first second")
        editor.rejectWrites = false
        editor.delivery.preview("first second third")
        editor.delivery.deliver("first second third")

        assertEquals(listOf("first", " second"), editor.attempts)
        assertEquals("Draft: first", editor.text)
        assertEquals(listOf("first second third" to false), editor.completions)
    }

    @Test fun rejectedFinalTailKeepsAcceptedTextAndReportsFullTranscript() {
        val editor = Editor()
        editor.delivery.preview("first")
        editor.type(" edited")
        editor.rejectWrites = true
        editor.delivery.deliver("first second")

        assertEquals(listOf("first", " second"), editor.attempts)
        assertEquals("Draft: first edited", editor.text)
        assertEquals(listOf("first second" to false), editor.completions)
    }

    @Test fun switchingToAnUnsupportedEngineUsesFinalOnlyForTheNextSession() {
        val supported = Editor()
        supported.delivery.preview("first")
        supported.delivery.deliver("first second")
        assertEquals(listOf("first", " second"), supported.writes)

        val unsupported = Editor(supportsSegmentPreview = false)
        unsupported.delivery.preview("first")
        assertTrue(unsupported.attempts.isEmpty())
        unsupported.delivery.deliver("first second")
        assertEquals(listOf("first second"), unsupported.writes)
        assertEquals(listOf("first second" to true), unsupported.completions)
    }
}
