package com.aleksejeei.amini.core.storage

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException
import java.io.IOException

class AttachmentContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (!mode.startsWith("r")) throw FileNotFoundException("Вложения доступны только для чтения")
        val context = context ?: throw FileNotFoundException("Контекст вложений недоступен")
        val reference = attachmentReference(uri) ?: throw FileNotFoundException("Неверная ссылка на вложение")
        val plaintext = AttachmentStore(context).readDecrypted(reference.fileId, reference.fileName)
            ?: throw FileNotFoundException("Вложение отсутствует или повреждено")
        val pipe = ParcelFileDescriptor.createPipe()
        val output = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        Thread {
            try {
                output.use { stream ->
                    stream.write(plaintext)
                    stream.flush()
                }
            } catch (error: IOException) {
            } finally {
                plaintext.fill(0)
            }
        }.start()
        return pipe[0]
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val context = context ?: return null
        val reference = attachmentReference(uri) ?: return null
        val plaintextSize = AttachmentStore(context).decryptedSize(reference.fileId, reference.fileName) ?: return null
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        cursor.addRow(arrayOf<Any>(reference.fileName, plaintextSize))
        return cursor
    }

    override fun getType(uri: Uri): String? {
        val fileName = attachmentReference(uri)?.fileName ?: return null
        val extension = fileName.substringAfterLast('.', "").lowercase()
        if (extension.isBlank() || extension == fileName.lowercase()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun attachmentReference(uri: Uri): AttachmentReference? {
        val segments = uri.pathSegments
        if (segments.size != 3 || segments[0] != ATTACHMENT_PATH) return null
        val fileId = segments[1]
        val fileName = segments[2]
        if (fileId.isBlank() || fileName.isBlank()) return null
        return AttachmentReference(fileId = fileId, fileName = fileName)
    }

    private data class AttachmentReference(
        val fileId: String,
        val fileName: String,
    )

    companion object {
        private const val ATTACHMENT_PATH = "attachment"
        private const val AUTHORITY_SUFFIX = ".attachmentprovider"

        fun contentUri(packageName: String, fileId: String, fileName: String): Uri =
            Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(packageName + AUTHORITY_SUFFIX)
                .appendPath(ATTACHMENT_PATH)
                .appendPath(fileId)
                .appendPath(fileName)
                .build()
    }
}
