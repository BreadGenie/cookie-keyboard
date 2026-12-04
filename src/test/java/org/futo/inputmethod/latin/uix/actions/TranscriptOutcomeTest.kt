package org.futo.inputmethod.latin.uix.actions

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptOutcomeTest {
    @Test fun allEditorAndHistoryOutcomesUseTheFullFinalTranscriptExactlyOnce() {
        val text = "first second"
        val cases = listOf(
            Triple(true, true, TranscriptOutcome.Inserted),
            Triple(true, false, TranscriptOutcome.InsertedWithoutHistory),
            Triple(false, true, TranscriptOutcome.OpenHistory),
            Triple(false, false, TranscriptOutcome.CopyTranscript(text))
        )
        for ((inserted, saved, expected) in cases) {
            val history = mutableListOf<String>()
            val outcomes = mutableListOf<TranscriptOutcome>()
            val writes = mutableListOf<String>()
            val delivery = VoiceResultDelivery(true, true, { true },
                write = { delta ->
                    writes.add(delta)
                    inserted || delta == "first"
                },
                completed = { full, accepted ->
                    outcomes += TranscriptOutcome.record(full, accepted) { history += it; saved }
                })
            delivery.preview("first")
            delivery.deliver(text)
            delivery.deliver(text)
            assertEquals(listOf("first", " second"), writes)
            assertEquals(listOf(text), history)
            assertEquals(listOf(expected), outcomes)
        }
    }
}
