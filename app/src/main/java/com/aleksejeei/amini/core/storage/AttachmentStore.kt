package com.aleksejeei.amini.core.storage

import android.content.Context
import com.aleksejeei.amini.core.crypto.AndroidKeyStoreLocalValueCipher
import com.aleksejeei.amini.core.crypto.LocalBinaryCipher
import java.io.File

class AttachmentStore(
    context: Context,
    private val cipher: LocalBinaryCipher = AndroidKeyStoreLocalValueCipher(ATTACHMENT_CIPHER_ALIAS),
) {
    private val root = File(context.applicationContext.filesDir, "attachments")

    init {
        migrateLegacyPlaintextFiles()
    }

    fun save(fileId: String, originalName: String, bytes: ByteArray): File {
        if (!root.exists()) root.mkdirs()
        val file = storageFile(fileId, originalName)
        writeEncrypted(file, bytes)
        prune(excluded = file)
        return file
    }

    fun existing(fileId: String, originalName: String): File? {
        val file = storageFile(fileId, originalName)
        if (!file.isFile) return null
        if (file.lastModified() < System.currentTimeMillis() - MAX_AGE_MILLIS) {
            file.delete()
            return null
        }
        return file
    }

    fun readDecrypted(fileId: String, originalName: String): ByteArray? {
        val file = existing(fileId, originalName) ?: return null
        val bytes = file.readBytes()
        if (bytes.size < FORMAT_MAGIC.size || !bytes.copyOfRange(0, FORMAT_MAGIC.size).contentEquals(FORMAT_MAGIC)) {
            return null
        }
        return cipher.decryptBytes(bytes.copyOfRange(FORMAT_MAGIC.size, bytes.size))
    }

    fun decryptedSize(fileId: String, originalName: String): Long? {
        val file = existing(fileId, originalName) ?: return null
        val overhead = FORMAT_MAGIC.size + GCM_IV_BYTES + GCM_TAG_BYTES
        return if (file.length() >= overhead) file.length() - overhead else null
    }


    private fun migrateLegacyPlaintextFiles() {
        val legacyFiles = try {
            root.listFiles()?.filter { it.isFile && !it.name.endsWith(".enc") && !it.name.endsWith(".tmp") }.orEmpty()
        } catch (error: SecurityException) {
            emptyList()
        }
        legacyFiles.forEach { legacy ->
            try {
                val encryptedFile = File(root, legacy.name + ".enc")
                writeEncrypted(encryptedFile, legacy.readBytes())
                legacy.delete()
            } catch (error: Exception) {
            }
        }
        root.listFiles()?.filter { it.isFile && it.name.endsWith(".tmp") }?.forEach { it.delete() }
    }

    private fun writeEncrypted(file: File, plaintext: ByteArray) {
        val encrypted = FORMAT_MAGIC + cipher.encryptBytes(plaintext)
        val temporary = File(file.parentFile, file.name + ".tmp")
        temporary.writeBytes(encrypted)
        if (!temporary.renameTo(file)) {
            file.writeBytes(encrypted)
            temporary.delete()
        }
    }

    private fun prune(excluded: File) {
        val now = System.currentTimeMillis()
        val files = root.listFiles()?.filter { it.isFile && it.name.endsWith(".enc") }.orEmpty()
        files.filter { it.lastModified() < now - MAX_AGE_MILLIS && it != excluded }.forEach { it.delete() }
        var total = files.filter { it.isFile }.sumOf { it.length() }
        files.filter { it.isFile && it != excluded }
            .sortedBy { it.lastModified() }
            .forEach { file ->
                if (total <= MAX_TOTAL_BYTES) return@forEach
                val length = file.length()
                if (file.delete()) total -= length
            }
    }

    private fun storageFile(fileId: String, originalName: String): File {
        val safeName = sanitizeFileName(originalName).ifBlank { "attachment" }.take(80)
        return File(root, "${sanitizeFileId(fileId)}-$safeName.enc")
    }

    private fun sanitizeFileId(fileId: String): String =
        fileId.lowercase().filter { char -> char.isDigit() || char in 'a'..'f' || char == '-' }.take(36)
            .ifBlank { "file" }

    private fun sanitizeFileName(name: String): String {
        val withoutPath = name.substringAfterLast('/').substringAfterLast('\\')
        return withoutPath.map { char ->
            if (char.isLetterOrDigit() || char == '.' || char == '-' || char == '_') char else '_'
        }.joinToString("")
    }

    companion object {
        const val ATTACHMENT_CIPHER_ALIAS = "amini_attachment_cipher_v1"
        private val FORMAT_MAGIC = "AMINIENC1".toByteArray(Charsets.US_ASCII)
        private const val GCM_IV_BYTES = 12L
        private const val GCM_TAG_BYTES = 16L
        private const val MAX_AGE_MILLIS = 30L * 24L * 60L * 60L * 1000L
        private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L
    }
}
