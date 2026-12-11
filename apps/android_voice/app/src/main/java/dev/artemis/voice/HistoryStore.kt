package dev.artemis.voice

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import android.util.JsonWriter
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SessionSummary(val id: String, val goal: String, val status: String, val startedAt: Long)

/** App-private, opt-in evidence store. Never receives provider keys or microphone audio. */
class HistoryStore internal constructor(context: Context, databaseName: String = "sessions.db") {
    companion object {
        @Volatile private var instance: HistoryStore? = null
        fun get(context: Context): HistoryStore = instance ?: synchronized(this) {
            instance ?: HistoryStore(context.applicationContext).also { instance = it }
        }
    }
    private val helper = object : SQLiteOpenHelper(context, databaseName, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE sessions (
                id TEXT PRIMARY KEY, goal TEXT NOT NULL, profile TEXT NOT NULL,
                started_at INTEGER NOT NULL, ended_at INTEGER, status TEXT NOT NULL,
                result TEXT NOT NULL DEFAULT '')""")
            db.execSQL("""CREATE TABLE events (
                id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL,
                turn INTEGER NOT NULL, kind TEXT NOT NULL, message TEXT NOT NULL,
                elapsed_ms INTEGER NOT NULL, FOREIGN KEY(session_id) REFERENCES sessions(id) ON DELETE CASCADE)""")
            db.execSQL("CREATE INDEX events_session ON events(session_id,id)")
        }
        override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("A non-destructive migration is required from $oldVersion to $newVersion.")
        }
    }
    private var recovered = false
    private fun database(): SQLiteDatabase = synchronized(helper) {
        val db = helper.writableDatabase
        if (!recovered) {
            db.execSQL("UPDATE sessions SET status='interrupted', ended_at=? WHERE status='running'", arrayOf(System.currentTimeMillis()))
            recovered = true
        }
        db
    }
    suspend fun start(goal: String, profile: RunProfile): RunJournal = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val started = SystemClock.elapsedRealtime()
        database().insertOrThrow("sessions", null, ContentValues().apply {
            put("id", id); put("goal", goal); put("profile", profile.name)
            put("started_at", System.currentTimeMillis()); put("status", "running")
        })
        object : RunJournal {
            override suspend fun append(event: StepEvent) = withContext(Dispatchers.IO) {
                database().insertOrThrow("events", null, ContentValues().apply {
                    put("session_id", id); put("turn", event.turn); put("kind", event.kind)
                    put("message", event.message); put("elapsed_ms", SystemClock.elapsedRealtime() - started)
                })
                Unit
            }
            override suspend fun finish(outcome: RunOutcome) = withContext(Dispatchers.IO) {
                database().update("sessions", ContentValues().apply {
                    put("status", if (outcome.succeeded) "passed" else "failed")
                    put("result", outcome.message); put("ended_at", System.currentTimeMillis())
                }, "id=? AND status='running'", arrayOf(id))
                Unit
            }
        }
    }
    internal fun close() = helper.close()

    suspend fun recent(): List<SessionSummary> = withContext(Dispatchers.IO) {
        database().query("sessions", arrayOf("id", "goal", "status", "started_at"), null, null, null, null, "started_at DESC", "20").use { cursor ->
            buildList { while (cursor.moveToNext()) add(SessionSummary(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getLong(3))) }
        }
    }
    suspend fun events(id: String): List<StepEvent> = withContext(Dispatchers.IO) {
        database().query("events", arrayOf("turn", "kind", "message"), "session_id=?", arrayOf(id), null, null, "id DESC", "100").use { cursor ->
            buildList { while (cursor.moveToNext()) add(StepEvent(cursor.getInt(0), cursor.getString(1), cursor.getString(2))) }.reversed()
        }
    }
    suspend fun deleteAll() = withContext(Dispatchers.IO) { database().delete("sessions", null, null); Unit }

    /** Stream an explicit user-selected export instead of loading unbounded history into RAM. */
    suspend fun export(id: String, output: OutputStream) = withContext(Dispatchers.IO) {
        val db = database()
        JsonWriter(output.bufferedWriter()).use { writer ->
            writer.beginObject().name("schema_version").value(1L)
            db.query("sessions", null, "id=?", arrayOf(id), null, null, null).use { cursor ->
                check(cursor.moveToFirst()) { "Session no longer exists." }
                writer.name("session").beginObject()
                for (name in listOf("id", "goal", "profile", "status", "result")) writer.name(name).value(cursor.getString(cursor.getColumnIndexOrThrow(name)))
                writer.name("started_at").value(cursor.getLong(cursor.getColumnIndexOrThrow("started_at")))
                val ended = cursor.getColumnIndexOrThrow("ended_at")
                writer.name("ended_at")
                if (cursor.isNull(ended)) writer.nullValue() else writer.value(cursor.getLong(ended))
                writer.endObject()
            }
            writer.name("events").beginArray()
            db.query("events", arrayOf("turn", "kind", "message", "elapsed_ms"), "session_id=?", arrayOf(id), null, null, "id ASC").use { cursor ->
                while (cursor.moveToNext()) {
                    writer.beginObject().name("turn").value(cursor.getLong(0)).name("kind").value(cursor.getString(1))
                        .name("message").value(cursor.getString(2)).name("elapsed_ms").value(cursor.getLong(3)).endObject()
                }
            }
            writer.endArray().endObject()
        }
    }
}

object VolatileJournal : RunJournal {
    override suspend fun append(event: StepEvent) = Unit
    override suspend fun finish(outcome: RunOutcome) = Unit
}
