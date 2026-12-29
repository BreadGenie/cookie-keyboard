package org.futo.voiceinput.shared.provisioning

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Private, verified installation of a single-file Whisper catalog model.
 *
 * Mirrors [ParakeetStore]'s contract: only a fully verified file is published,
 * an explicit update replaces the working file only after its replacement is
 * verified, and a failed or cancelled install never disturbs the active model.
 * [root] is injectable so the state machine is testable without Android.
 */
class WhisperStore(
    private val root: File,
    private val artifact: CatalogArtifact,
    val fileName: String = artifact.name,
) {
    val target: File get() = File(root, fileName)
    private val staging: File get() = File(root, "$fileName.download")

    private val readyMarker: File get() = File(root, "$fileName.ready")
    private fun identity(file: File): String = "${artifact.sha256}:${file.length()}:${file.lastModified()}"

    fun isReady(): Boolean = runCatching {
        target.isFile && target.length() == artifact.bytes &&
            readyMarker.readText() == identity(target)
    }.getOrDefault(false)

    /** Install or, with [force], replace after full verification. */
    fun install(
        source: () -> InputStream,
        progress: (Long, Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {},
        force: Boolean = false,
    ) = owner.withLock {
        if (!force && isReady()) return@withLock
        staging.delete()
        val stagedMarker = File(root, "$fileName.ready.download")
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var count = 0L
        val max = artifact.bytes
        try {
            source().use { input ->
                staging.outputStream().use { output ->
                    while (true) {
                        checkCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        if (count > max) throw IOException("Import exceeds size limit")
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        progress(count.coerceAtMost(max), max)
                    }
                    output.fd.sync()
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (count != artifact.bytes || hash != artifact.sha256)
                throw IOException("Wrong or corrupt model file")
            checkCancelled()
            stagedMarker.writeText(identity(staging))
            Files.move(staging.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Files.move(stagedMarker.toPath(), readyMarker.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
            stagedMarker.delete()
        }
    }

    fun delete() = owner.withLock {
        target.delete()
        readyMarker.delete()
        staging.delete()
    }

    companion object {
        private val owner = ReentrantLock()

        fun verify(file: File, artifact: CatalogArtifact): Boolean {
            if (!file.isFile || file.length() != artifact.bytes) return false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) } == artifact.sha256
        }
    }
}
