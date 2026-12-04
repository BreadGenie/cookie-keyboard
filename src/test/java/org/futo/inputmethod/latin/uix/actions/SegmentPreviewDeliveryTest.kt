package org.futo.inputmethod.latin.uix.actions

import org.junit.Assert.assertEquals
import org.junit.Test

/** Dedup, focus/cancel, and final-tail rules for editable segment delivery. */
class SegmentPreviewDeliveryTest {
    private class Editor {
        var text = "Draft: "
        private var cursor = text.length
        var focused = true
        var rejectWrites = false
        val writes = mutableListOf<String>()

        val delivery = SegmentDelivery(
            write = { segment ->
                if (!focused || rejectWrites) false else {
                    text = text.substring(0, cursor) + segment + text.substring(cursor)
                    cursor += segment.length
                    writes.add(segment)
                    true
                }
            },
            isFocused = { focused }
        )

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
        editor.delivery.finish("one two three")
        editor.delivery.finish("one two three") // late duplicate final

        assertEquals(listOf("one", " two", " three"), editor.writes)
        assertEquals("Draft: one two three", editor.text)
    }

    @Test fun overlappingBoundaryIsNotDeliveredTwice() {
        val editor = Editor()
        editor.delivery.preview("alpha beta")
        editor.delivery.preview("alpha beta")
        editor.delivery.preview("alpha beta gamma")
        editor.delivery.finish("alpha beta gamma delta")

        assertEquals(listOf("alpha beta", " gamma", " delta"), editor.writes)
        assertEquals("Draft: alpha beta gamma delta", editor.text)
    }

    @Test fun staleOrRevisedPreviewDoesNotAppendDuplicates() {
        val editor = Editor()
        editor.delivery.preview("alpha beta")
        editor.delivery.preview("alpha")
        editor.delivery.preview("alpha revised")
        editor.delivery.finish("alpha beta gamma")

        assertEquals(listOf("alpha beta", " gamma"), editor.writes)
    }

    @Test fun cancelKeepsDeliveredSegmentsAndUserEdits() {
        val editor = Editor()
        editor.delivery.preview("first segment")
        editor.type(" edited")
        editor.delivery.cancel()
        editor.delivery.preview("first segment second segment")
        editor.delivery.finish("first segment second segment")

        assertEquals(listOf("first segment"), editor.writes)
        assertEquals("Draft: first segment edited", editor.text)
    }

    @Test fun focusLossRejectsPendingSpeechWithoutRevokingCommittedText() {
        val editor = Editor()
        editor.delivery.preview("first")
        editor.focused = false
        editor.delivery.preview("first second")
        editor.delivery.finish("first second")

        assertEquals(listOf("first"), editor.writes)
        assertEquals("Draft: first", editor.text)
    }

    @Test fun failedEditorWriteStopsLaterSegments() {
        val editor = Editor()
        editor.delivery.preview("first")
        editor.rejectWrites = true
        editor.delivery.preview("first second")
        editor.delivery.finish("first second")

        assertEquals(listOf("first"), editor.writes)
        assertEquals("Draft: first", editor.text)
    }
}
