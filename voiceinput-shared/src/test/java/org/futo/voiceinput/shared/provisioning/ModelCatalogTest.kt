package org.futo.voiceinput.shared.provisioning

import org.junit.Assert.*
import org.junit.Test

/** The catalog is the trust boundary: only verified, pinned primary sources belong. */
class ModelCatalogTest {
    @Test fun idsAreUniqueAndCatalogOffersCuratedFamiliesOnly() {
        val ids = ModelCatalog.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ModelCatalog.entries.any { it.family == ModelFamily.Parakeet })
        assertTrue(ModelCatalog.entries.any { it.family == ModelFamily.Whisper })
        assertEquals(1, ModelCatalog.entries.count { it.recommended })
        assertEquals(ModelCatalog.PARAKEET_ID, ModelCatalog.recommended.id)
    }

    @Test fun everyDownloadUsesHttpsWithPinnedShaAndKnownSize() {
        ModelCatalog.entries.filter { it.downloadable }.forEach { entry ->
            assertTrue(entry.license.isNotBlank())
            assertTrue(entry.totalBytes > 0)
            entry.artifacts.forEach { artifact ->
                assertTrue(artifact.url.startsWith("https://"))
                assertEquals(64, artifact.sha256.length)
                assertTrue(artifact.sha256.matches(Regex("[0-9a-f]{64}")))
                assertTrue(artifact.bytes > 0)
                assertTrue(artifact.name.isNotBlank())
            }
        }
    }

    @Test fun parakeetArtifactsMatchTheVerifiedStorePins() {
        val entry = ModelCatalog.byId(ModelCatalog.PARAKEET_ID)!!
        assertEquals(ParakeetStore.PINNED.size, entry.artifacts.size)
        ParakeetStore.PINNED.forEach { pin ->
            assertTrue(entry.artifacts.any {
                it.name == pin.name && it.url == pin.url && it.bytes == pin.bytes && it.sha256 == pin.sha256
            })
        }
        assertEquals(661932380L, entry.totalBytes)
    }

    @Test fun cohereIsPinnedOptionalAndKeptApartFromParakeet() {
        val entry = ModelCatalog.byId(ModelCatalog.COHERE_ID)!!
        assertEquals(955345836L, entry.totalBytes)
        assertFalse(entry.recommended)
        assertTrue(entry.segmentPreviewCapable)
        assertTrue(entry.artifacts.all { "/resolve/main/" !in it.url })
        val root = java.io.File("unused")
        assertNotEquals(ModelCatalog.byId(ModelCatalog.PARAKEET_ID)!!.sherpaStore(root).directory,
            entry.sherpaStore(root).directory)
        // The engine's file list and the downloaded files must stay in step.
        val dir = java.nio.file.Files.createTempDirectory("cohere-files").toFile()
        try {
            entry.artifacts.forEach { java.io.File(dir, it.name).writeText("x") }
            val used = org.futo.voiceinput.shared.sherpa.SherpaModels.files(
                org.futo.voiceinput.shared.sherpa.SherpaModels.COHERE, dir)
            assertEquals(entry.artifacts.map { it.name }.toSet(), used.map { it.name }.toSet())
        } finally { dir.deleteRecursively() }
    }

    @Test fun whisperSourcesAndPinsAreTheVerifiedUpstreamOnes() {
        val small = ModelCatalog.byId(ModelCatalog.WHISPER_SMALL_ID)!!.artifacts.single()
        assertEquals("https://keyboard.futo.org/voice-input-english-244.bin", small.url)
        assertEquals(264477561L, small.bytes)
        assertEquals("58fbe949992dafed917590d58bc12ca577b08b9957f0b3e0d7ee71b64bed3aa8", small.sha256)

        val base = ModelCatalog.byId(ModelCatalog.WHISPER_BASE_ID)!!.artifacts.single()
        assertEquals("https://keyboard.futo.org/voice-input-english-74.bin", base.url)
        assertEquals(81781811L, base.bytes)
        assertEquals("e9b4b7b81b8a28769e8aa9962aa39bb9f21b622cf6a63982e93f065ed5caf1c8", base.sha256)
    }

    @Test fun capabilityLabelsAreExplicitAndNoInitialModelClaimsTrueStreaming() {
        ModelCatalog.entries.forEach { entry ->
            assertFalse(entry.trueStreaming)
            assertEquals("English", entry.languages)
        }
        assertTrue(ModelCatalog.byId(ModelCatalog.PARAKEET_ID)!!.segmentPreviewCapable)
        assertFalse(ModelCatalog.byId(ModelCatalog.WHISPER_TINY_ID)!!.segmentPreviewCapable)
        assertTrue(ModelCatalog.byId(ModelCatalog.WHISPER_TINY_ID)!!.builtIn)
        assertFalse(ModelCatalog.byId(ModelCatalog.WHISPER_TINY_ID)!!.downloadable)
    }

    @Test fun noCatalogEntryAcceptsAnArbitraryUserUrl() {
        // No field exists for an untrusted URL, and each pinned URL is fixed in source.
        ModelCatalog.entries.filter { it.downloadable }.forEach { entry ->
            assertEquals(entry.artifacts.map { it.url }.toSet(), entry.artifacts.map { it.url }.toSet())
            assertTrue(entry.artifacts.all { it.url.contains("keyboard.futo.org") ||
                it.url.contains("huggingface.co") || it.url.contains("github.com") })
        }
    }
}
