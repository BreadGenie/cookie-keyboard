package org.futo.inputmethod.latin.uix.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDraftSafetyTest {
    private class Editor {
        var text = "Keep selected draft."
        var focused = true
        var acceptWrite = true
        val writes = mutableListOf<String>()
        val completions = mutableListOf<Pair<String, Boolean>>()
        val voice = VoiceResultDelivery(
            previewEnabled = false,
            supportsSegmentPreview = true,
            isFocused = { focused },
            write = { replacement ->
                writes.add(replacement)
                if (acceptWrite) text = text.replaceRange(5, 13, replacement)
                acceptWrite
            },
            completed = { transcript, inserted -> completions.add(transcript to inserted) }
        )
    }

    @Test fun previewLeavesSelectionUntouchedUntilFinalResult() {
        val editor = Editor()
        editor.voice.preview("unfinished")
        editor.voice.preview("unfinished sentence")
        assertEquals("Keep selected draft.", editor.text)
        assertTrue(editor.writes.isEmpty())

        editor.voice.deliver("replacement")

        assertEquals("Keep replacement draft.", editor.text)
        assertEquals(listOf("replacement"), editor.writes)
        assertEquals(listOf("replacement" to true), editor.completions)
    }

    @Test fun cancellationPreservesSelectedDraftAndRejectsLateCallbacks() {
        val editor = Editor()
        editor.voice.invalidate()
        editor.voice.preview("unfinished")
        editor.voice.deliver("late")

        assertEquals("Keep selected draft.", editor.text)
        assertTrue(editor.writes.isEmpty())
        assertTrue(editor.completions.isEmpty())
    }

    @Test fun blankRecognitionPreservesSelectionAndCompletesWithoutAnEditorWrite() {
        for (transcript in listOf("", " \n\t ")) {
            val editor = Editor()
            editor.voice.deliver(transcript)

            assertEquals("Keep selected draft.", editor.text)
            assertTrue(editor.writes.isEmpty())
            assertEquals(listOf(transcript to true), editor.completions)
        }
    }

    @Test fun fieldChangeSuppressesDeliveryAndCompletion() {
        val editor = Editor()
        editor.focused = false
        editor.voice.deliver("stale")
        editor.focused = true
        editor.voice.deliver("stale")

        assertEquals("Keep selected draft.", editor.text)
        assertTrue(editor.writes.isEmpty())
        assertTrue(editor.completions.isEmpty())
    }

    @Test fun duplicateResultReplacesSelectionAndCompletesExactlyOnce() {
        val editor = Editor()
        repeat(3) { editor.voice.deliver("replacement") }
        editor.voice.invalidate()

        assertEquals("Keep replacement draft.", editor.text)
        assertEquals(listOf("replacement"), editor.writes)
        assertEquals(listOf("replacement" to true), editor.completions)
    }

    @Test fun transientHidePausesPreviewAndFinalDeliveryWithoutConsumingSession() {
        var suspended = false
        var focused = true
        val writes = mutableListOf<String>()
        val completions = mutableListOf<Pair<String, Boolean>>()
        val delivery = VoiceResultDelivery(
            previewEnabled = true,
            supportsSegmentPreview = true,
            isFocused = { focused },
            write = { replacement -> writes.add(replacement); true },
            completed = { transcript, inserted -> completions.add(transcript to inserted) },
            isSuspended = { suspended }
        )

        delivery.preview("first")
        // Keyboard transiently hidden in same editor: previews pause, not stop.
        suspended = true
        focused = false
        delivery.preview("first second")
        delivery.deliver("first second third")
        assertEquals(listOf("first"), writes)
        assertTrue(completions.isEmpty())

        // Same editor resumes: remaining speech delivers exactly once.
        suspended = false
        focused = true
        delivery.preview("first second")
        delivery.deliver("first second third")
        delivery.deliver("first second third")

        assertEquals(listOf("first", " second", " third"), writes)
        assertEquals(listOf("first second third" to true), completions)
    }

    @Test fun rejectedFinalWritePreservesDraftAndReportsFullTranscriptOnce() {
        val editor = Editor()
        editor.acceptWrite = false
        editor.voice.deliver("replacement")
        editor.acceptWrite = true
        editor.voice.deliver("replacement")

        assertEquals("Keep selected draft.", editor.text)
        assertEquals(listOf("replacement"), editor.writes)
        assertEquals(listOf("replacement" to false), editor.completions)
    }
}
