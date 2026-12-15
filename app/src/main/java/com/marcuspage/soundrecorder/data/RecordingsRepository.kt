package com.marcuspage.soundrecorder.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A single finished recording as exposed to the UI. */
data class Recording(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSeconds: Long,
) {
    /** File name without the `.m4a` extension. */
    val title: String
        get() = displayName.substringBeforeLast('.', displayName)
}

/**
 * Reads and writes recordings through [MediaStore], so files are owned by the
 * app but still visible to file managers, the Files app and other players.
 *
 * Recordings are written to `Music/SoundRecorder/` as M4A (AAC-LC in an MP4
 * container). While a recording is in progress the row is marked pending, which
 * keeps it hidden from other apps and from our own list until it is finalised.
 */
class RecordingsRepository(private val context: Context) {

    private val contentResolver get() = context.contentResolver

    private val collection: Uri =
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** All finished recordings in the app's folder, newest first. */
    suspend fun loadRecordings(): List<Recording> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        val selection = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?" +
            " AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val selectionArgs = arrayOf("$RELATIVE_PATH/%")

        val recordings = mutableListOf<Recording>()
        contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

            while (cursor.moveToNext()) {
                recordings += Recording(
                    uri = ContentUris.withAppendedId(collection, cursor.getLong(idColumn)),
                    displayName = cursor.getString(nameColumn) ?: DEFAULT_FILE_NAME,
                    durationMs = cursor.getLong(durationColumn),
                    sizeBytes = cursor.getLong(sizeColumn),
                    dateAddedSeconds = cursor.getLong(dateColumn),
                )
            }
        }
        recordings
    }

    /**
     * Inserts a pending MediaStore row and returns its URI. Recording straight
     * into this row means even hour-long files are never copied twice.
     */
    fun createPendingRecording(baseName: String? = null): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, newFileName(baseName))
            put(MediaStore.Audio.Media.MIME_TYPE, MIME_TYPE)
            put(MediaStore.Audio.Media.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        return runCatching { contentResolver.insert(collection, values) }.getOrNull()
    }

    /** Publishes a recording so other apps can see it. */
    fun finalizeRecording(uri: Uri) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        runCatching { contentResolver.update(uri, values, null, null) }
    }

    suspend fun delete(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching { contentResolver.delete(uri, null, null) }.getOrDefault(0) > 0
    }

    /** Synchronous delete used when a recording never produced usable audio. */
    fun deleteBlocking(uri: Uri) {
        runCatching { contentResolver.delete(uri, null, null) }
    }

    suspend fun rename(uri: Uri, newName: String): Boolean = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$newName$FILE_EXTENSION")
        }
        runCatching { contentResolver.update(uri, values, null, null) }.getOrDefault(0) > 0
    }

    private fun newFileName(baseName: String?): String = if (baseName != null) {
        "${baseName.replace('/', '-').trim()}$FILE_EXTENSION"
    } else {
        "$NAME_PREFIX ${timestampFormatter.format(LocalDateTime.now())}$FILE_EXTENSION"
    }

    companion object {
        /** Folder inside `Music/` that holds every recording. */
        const val FOLDER_NAME = "SoundRecorder"

        // Not a `const`: Environment.DIRECTORY_MUSIC is a Java field, not a Kotlin constant.
        private val RELATIVE_PATH = "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME"
        private const val MIME_TYPE = "audio/mp4"
        private const val FILE_EXTENSION = ".m4a"
        private const val NAME_PREFIX = "Recording"
        private const val DEFAULT_FILE_NAME = "Recording$FILE_EXTENSION"

        private val timestampFormatter: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss", Locale.US)
    }
}
