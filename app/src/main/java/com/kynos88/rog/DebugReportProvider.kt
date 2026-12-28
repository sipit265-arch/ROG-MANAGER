package com.kynos88.rog

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/** Read-only, grant-only content provider used to share generated diagnostic ZIP files. */
class DebugReportProvider : ContentProvider() {
    private fun reportFile(uri: Uri): File? {
        val name = uri.pathSegments.lastOrNull()?.takeIf { it.endsWith(".zip", ignoreCase = true) } ?: return null
        if (name.contains('/') || name.contains('\\') || name == "." || name == "..") return null
        val base = File(context?.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
            ?: context?.filesDir ?: return null, "ROG MANAGER/Debug Reports/Release 1.0").canonicalFile
        val candidate = File(base, name).canonicalFile
        return candidate.takeIf { it.parentFile == base && it.isFile }
    }

    override fun onCreate(): Boolean = true
    override fun getType(uri: Uri): String = "application/zip"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val file = reportFile(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns)
        cursor.addRow(columns.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r") { "Debug reports are read-only" }
        val file = reportFile(uri) ?: throw java.io.FileNotFoundException("Debug report not found")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read only")
}
