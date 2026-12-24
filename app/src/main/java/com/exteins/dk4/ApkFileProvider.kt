package com.exteins.dk4

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Lightweight, zero-dependency ContentProvider that exposes only downloaded APK
 * updates under cacheDir/updates/ to the Android system package installer.
 */
class ApkFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.exteins.dk4.apkprovider"
        const val APK_MIME = "application/vnd.android.package-archive"

        fun uriForApk(fileName: String): Uri =
            Uri.parse("content://$AUTHORITY/$fileName")
    }

    override fun onCreate(): Boolean = true

    private fun resolveSafeApk(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("No context")
        val name = uri.lastPathSegment ?: throw FileNotFoundException("Missing filename")
        if (name.contains("..") || name.contains('/') || name.contains('\\') || !name.endsWith(".apk")) {
            throw FileNotFoundException("Invalid APK name")
        }
        val updatesDir = File(ctx.cacheDir, "updates").canonicalFile
        val target = File(updatesDir, name).canonicalFile
        if (target.parentFile != updatesDir || !target.isFile) {
            throw FileNotFoundException("APK not found: $name")
        }
        return target
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveSafeApk(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = APK_MIME

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveSafeApk(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = arrayOfNulls<Any>(cols.size)
        for (i in cols.indices) {
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> row[i] = file.name
                OpenableColumns.SIZE -> row[i] = file.length()
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
