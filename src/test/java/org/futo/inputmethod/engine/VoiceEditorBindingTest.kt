package org.futo.inputmethod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEditorBindingTest {
    private val connection = Any()
    private val editor = VoiceEditorIdentity("com.example.app", 7, "composer", 0x20001)
    private val otherField = VoiceEditorIdentity("com.example.app", 9, "search", 0x20001)
    private val otherApp = VoiceEditorIdentity("com.other.app", 7, "composer", 0x20001)
    private val otherType = VoiceEditorIdentity("com.example.app", 7, "composer", 0x20002)

    @Test fun transientHideSuspendsAndSameEditorResumeReactivates() {
        val binding = VoiceEditorBinding(editor, connection, generation = 1)
        binding.suspend()
        assertEquals(VoiceEditorBinding.State.Suspended, binding.state)
        assertTrue(binding.isSuspended)

        assertTrue(binding.resume(editor, connection, generation = 2))
        assertEquals(VoiceEditorBinding.State.Active, binding.state)
        assertEquals(2, binding.generation)
    }

    @Test fun resumeIntoDifferentEditorInvalidatesPermanently() {
        for (candidate in listOf(otherField, otherApp, otherType)) {
            val binding = VoiceEditorBinding(editor, connection, generation = 1)
            binding.suspend()
            assertFalse(binding.resume(candidate, connection, generation = 2))
            assertEquals(VoiceEditorBinding.State.Invalidated, binding.state)
            // Even the originating editor cannot revive it afterwards.
            assertFalse(binding.resume(editor, connection, generation = 3))
        }
    }

    @Test fun sameIdentityOnAnotherConnectionCannotResume() {
        // Two inputs in one WebView can report identical EditorInfo.
        val binding = VoiceEditorBinding(editor, connection, generation = 1)
        binding.suspend()
        assertFalse(binding.matches(editor, Any()))
        assertFalse(binding.resume(editor, Any(), generation = 2))
        assertEquals(VoiceEditorBinding.State.Invalidated, binding.state)
    }

    @Test fun trueFinishWhileSuspendedCannotBeResumed() {
        val binding = VoiceEditorBinding(editor, connection, generation = 1)
        binding.suspend()
        binding.invalidate()
        assertFalse(binding.resume(editor, connection, generation = 2))
        assertEquals(VoiceEditorBinding.State.Invalidated, binding.state)
    }

    @Test fun closeIsTerminalAndSuspendIsIdempotent() {
        val binding = VoiceEditorBinding(editor, connection, generation = 1)
        binding.suspend()
        binding.suspend()
        assertEquals(VoiceEditorBinding.State.Suspended, binding.state)
        binding.close()
        binding.suspend()
        assertFalse(binding.resume(editor, connection, generation = 2))
        assertEquals(VoiceEditorBinding.State.Closed, binding.state)
    }
}
