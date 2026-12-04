package org.futo.inputmethod.engine.general

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionTextTransactionTest {
    private class Editor {
        var text = "Keep selected draft."
        private var selectionEnd = 13
        var writes = 0
        var finishes = 0

        val transaction = ActionTextTransaction(
            prepare = {},
            writePartial = ::replaceSelection,
            writeFinal = ::replaceSelection,
            finish = { finishes++ }
        )

        private fun replaceSelection(value: String) {
            text = text.take(5) + value + text.drop(selectionEnd)
            selectionEnd = 5 + value.length
            writes++
        }
    }

    @Test fun cancelledLivePreviewIsRemovedWithoutCommittingIt() {
        val operations = mutableListOf<String>()
        val transaction = ActionTextTransaction(
            prepare = {},
            writePartial = { operations.add("preview $it") },
            writeFinal = { operations.add("commit $it") },
            finish = { operations.add("finish") },
            discardPartial = { operations.add("discard") }
        )

        transaction.updatePartial("words")
        transaction.cancel()
        transaction.commit("late final")

        assertEquals(listOf("preview words", "discard", "finish"), operations)
    }

    @Test fun cancellationWithoutPreviewPreservesSelectedDraftAndRejectsLateText() {
        val editor = Editor()
        editor.transaction.cancel()
        editor.transaction.commit("late")
        editor.transaction.cancel()

        assertEquals("Keep selected draft.", editor.text)
        assertEquals(0, editor.writes)
        assertEquals(1, editor.finishes)
    }

    @Test fun composingClientsKeepTheirLastPartialOnCancel() {
        val editor = Editor()
        editor.transaction.updatePartial("partial")
        editor.transaction.cancel()

        assertEquals("Keep partial draft.", editor.text)
        assertEquals(2, editor.writes)
        assertEquals(1, editor.finishes)
    }

    @Test fun emptyComposingUpdateStillGetsFinalized() {
        val editor = Editor()
        editor.transaction.updatePartial("")
        editor.transaction.cancel()

        assertEquals("Keep  draft.", editor.text)
        assertEquals(2, editor.writes)
        assertEquals(1, editor.finishes)
    }

    @Test fun fieldChangeInvalidationRejectsPartialFinalAndCancelWrites() {
        val editor = Editor()
        editor.transaction.invalidate()
        editor.transaction.updatePartial("stale")
        editor.transaction.commit("stale")
        editor.transaction.cancel()

        assertEquals("Keep selected draft.", editor.text)
        assertEquals(0, editor.writes)
        assertEquals(0, editor.finishes)
    }

    @Test fun cursorRefreshCanInvalidateBeforeEditorWrite() {
        var writes = 0
        lateinit var transaction: ActionTextTransaction
        transaction = ActionTextTransaction(
            prepare = { transaction.invalidate() },
            writePartial = { writes++ },
            writeFinal = { writes++ },
            finish = {}
        )

        transaction.commit("stale")

        assertEquals(0, writes)
    }
}
