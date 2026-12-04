package org.futo.voiceinput.shared.provisioning

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

/** Verified install, safe update, cancel and delete for a single-file model. */
class WhisperStoreTest {
    private val bytes = "verified whisper bytes".toByteArray()
    private val artifact = CatalogArtifact("model.bin", "https://example.invalid/model", bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    private fun fixture(test: (File, WhisperStore) -> Unit) {
        val root = Files.createTempDirectory("whisper-store").toFile()
        try { test(root, WhisperStore(root, artifact)) } finally { root.deleteRecursively() }
    }
    private fun source(data: ByteArray): () -> InputStream = { ByteArrayInputStream(data) }

    @Test fun publishesOnlyAfterVerifiedBytes() = fixture { _, store ->
        assertFalse(store.isReady())
        store.install(source(bytes))
        assertTrue(store.isReady())
        assertArrayEquals(bytes, store.target.readBytes())
        assertFalse(File(store.target.parentFile, "model.bin.download").exists())
    }

    @Test fun corruptFileNeverBecomesReadyAndLeavesNoStage() = fixture { _, store ->
        try { store.install(source("bad".toByteArray())); fail("Expected verification failure") }
        catch (_: IOException) {}
        assertFalse(store.isReady())
        assertFalse(store.target.exists())
        assertFalse(File(store.target.parentFile, "model.bin.download").exists())
    }

    @Test fun cancelCleansStageAndCanRetry() = fixture { _, store ->
        try {
            store.install(source(bytes), checkCancelled = { throw java.util.concurrent.CancellationException() })
            fail("Expected cancellation")
        } catch (_: java.util.concurrent.CancellationException) {}
        assertFalse(store.isReady())
        assertFalse(File(store.target.parentFile, "model.bin.download").exists())
        store.install(source(bytes))
        assertTrue(store.isReady())
    }

    @Test fun updateKeepsWorkingModelUntilVerifiedReplacement() = fixture { root, store ->
        store.install(source(bytes))
        val old = store.target.readBytes()
        val replacement = "new verified bytes".toByteArray()
        val replacementArtifact = CatalogArtifact("model.bin", artifact.url, replacement.size.toLong(),
            MessageDigest.getInstance("SHA-256").digest(replacement).joinToString("") { "%02x".format(it) })
        val updater = WhisperStore(root, replacementArtifact)
        val first = ModelCatalog.byId(ModelCatalog.WHISPER_BASE_ID)!!.copy(
            targetFileName = artifact.name, artifacts = listOf(artifact))
        val latest = first.copy(artifacts = listOf(replacementArtifact))
        val history = listOf(first)
        assertEquals(ModelInstallState.Current, first.installation(root))
        assertEquals(ModelInstallState.Missing, latest.installation(root))
        assertEquals(ModelInstallState.UpdateAvailable, latest.installation(root, history))
        try { updater.install(source("corrupt".toByteArray()), force = true); fail("Expected failure") }
        catch (_: IOException) {}
        assertArrayEquals(old, store.target.readBytes())
        assertTrue(store.isReady())

        assertEquals(ModelInstallState.UpdateAvailable, latest.installation(root, history))
        updater.install(source(replacement), force = true)
        assertEquals(ModelInstallState.Current, latest.installation(root, history))
        assertArrayEquals(replacement, store.target.readBytes())
        assertFalse(store.isReady())
    }

    @Test fun deleteRemovesOnlyThisModel() = fixture { _, store ->
        store.install(source(bytes))
        store.delete()
        assertFalse(store.isReady())
        assertFalse(store.target.exists())
    }
}
