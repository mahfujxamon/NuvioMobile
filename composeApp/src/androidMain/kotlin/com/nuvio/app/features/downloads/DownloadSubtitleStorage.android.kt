package com.nuvio.app.features.downloads

import android.util.AtomicFile
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.net.URI

internal actual class DownloadSubtitleStorage actual constructor(localVideoUri: String) {
    private val directory = File(File(URI(localVideoUri)).path + ".subtitles")

    actual fun read(fileName: String): String? =
        runCatching { AtomicFile(file(fileName)).readFully().decodeToString() }.getOrNull()

    actual fun write(fileName: String, text: String) {
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create subtitle directory" }
        val file = AtomicFile(file(fileName))
        val output = file.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    actual fun localFileUri(fileName: String): String? =
        file(fileName).takeIf { it.isFile }?.toURI()?.toString()

    actual fun exportToDownloads(displayName: String, text: String): Boolean = runCatching {
        require(displayName.isNotBlank() && File(displayName).name == displayName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = DownloadSubtitleMediaStore.resolver ?: return@runCatching false
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativePath = Environment.DIRECTORY_DOWNLOADS + "/Nuvio/Subtitles/"
            val projection = arrayOf(MediaStore.MediaColumns._ID)
            val existing = resolver.query(
                collection,
                projection,
                MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                arrayOf(displayName, relativePath),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) android.content.ContentUris.withAppendedId(
                    collection,
                    cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)),
                ) else null
            }
            val uri = existing ?: resolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, subtitleMimeType(displayName))
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                },
            ) ?: return@runCatching false
            resolver.openOutputStream(uri, if (existing == null) "w" else "wt")?.use {
                it.write(text.toByteArray(Charsets.UTF_8))
            } ?: return@runCatching false
            if (existing == null) {
                check(resolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null) == 1)
            }
            true
        } else {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val target = File(File(downloads, "Nuvio/Subtitles").apply { mkdirs() }, displayName)
            target.writeText(text, Charsets.UTF_8)
            target.isFile
        }
    }.getOrDefault(false)

    actual fun remove() {
        directory.deleteRecursively()
    }

    private fun file(fileName: String): File {
        require(fileName.isNotBlank() && File(fileName).name == fileName && fileName != "." && fileName != "..")
        return File(directory, fileName)
    }
}

internal object DownloadSubtitleMediaStore {
    @Volatile var resolver: android.content.ContentResolver? = null
}

private fun subtitleMimeType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
    "srt" -> "application/x-subrip"
    "vtt" -> "text/vtt"
    "ass", "ssa" -> "text/x-ssa"
    else -> "text/plain"
}
