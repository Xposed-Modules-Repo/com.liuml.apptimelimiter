package com.liuml.apptimelimiter.migration

import android.content.Context
import android.util.AtomicFile
import java.io.File

/** Fixed, private, encrypted journals; never included in portable backups or diagnostic output. */
internal class PrivateRecoveryJournal(context: Context, private val purpose: String) : RecoveryTransaction.Journal {
    init { require(purpose in setOf(PORTABLE, MIGRATION)) }
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "recovery/$purpose.bin"))

    fun exists(): Boolean = file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()

    override fun read(): String? {
        if (!exists()) return null
        val bytes = file.openRead().use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                check(output.size().toLong() + count <= MAX_ENVELOPE_BYTES) { "recovery_too_large" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return MigrationCrypto.decryptRecovery(bytes, purpose).toString(Charsets.UTF_8)
    }

    override fun write(snapshot: String) {
        val plaintext = snapshot.toByteArray(Charsets.UTF_8)
        check(plaintext.size <= MAX_PLAINTEXT_BYTES) { "recovery_too_large" }
        val bytes = MigrationCrypto.encryptRecovery(plaintext, purpose)
        check(file.baseFile.parentFile?.let { it.isDirectory || it.mkdirs() } == true) { "recovery_directory_failed" }
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        check(read() == snapshot) { "recovery_verify_failed" }
    }

    override fun clear() {
        file.delete()
        check(!exists()) { "recovery_cleanup_failed" }
    }

    companion object {
        const val PORTABLE = "portable-import-v1"
        const val MIGRATION = "legacy-import-v1"
        const val MAX_PLAINTEXT_BYTES = 16 * 1024 * 1024
        const val MAX_ENVELOPE_BYTES = 24 * 1024 * 1024
    }
}
