package org.futo.inputmethod.latin.uix

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.PersistableBundle
import org.futo.inputmethod.latin.R
import java.io.File

internal fun copyVoiceTranscript(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText(context.getString(R.string.voice_transcript_history_title), text)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
    return try {
        clipboard.setPrimaryClip(clip)
        true
    } catch (_: RuntimeException) {
        false
    }
}

internal class VoiceTranscriptHistory(private val context: Context) {
    data class Entry(val id: Long, val text: String)

    fun add(text: String): Boolean {
        if (text.isBlank()) return false
        return write {
            beginTransaction()
            try {
                insertOrThrow("transcripts", null, ContentValues().apply { put("text", text) })
                execSQL(
                    "DELETE FROM transcripts WHERE id IN " +
                        "(SELECT id FROM transcripts ORDER BY id DESC LIMIT -1 OFFSET 10)"
                )
                setTransactionSuccessful()
            } finally {
                endTransaction()
            }
        }
    }

    fun latest(): List<Entry>? = try {
        open().use { database ->
            database.rawQuery("SELECT id, text FROM transcripts ORDER BY id DESC", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(Entry(cursor.getLong(0), cursor.getString(1)))
                }
            }
        }
    } catch (_: SQLiteException) {
        null
    }

    fun delete(id: Long): Boolean = write {
        delete("transcripts", "id = ?", arrayOf(id.toString()))
    }

    fun clear(): Boolean = write {
        delete("transcripts", null, null)
    }

    private inline fun write(operation: SQLiteDatabase.() -> Unit): Boolean = try {
        open().use(operation)
        true
    } catch (_: SQLiteException) {
        false
    }

    private fun open(): SQLiteDatabase {
        val file = File(context.noBackupFilesDir, "voice-transcripts.db")
        val database = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS transcripts " +
                    "(id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL)"
            )
            return database
        } catch (failure: SQLiteException) {
            database.close()
            throw failure
        }
    }
}
