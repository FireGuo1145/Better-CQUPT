package cn.edu.cqupt.better.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only pages fetched from the server advance the cursor. A send can finish before
 * polling has received earlier messages from other people. */
internal data class History(val rows: List<Message> = emptyList(), val afterId: Long = 0) {
    fun merge(messages: List<Message>, fetched: Boolean): History {
        if (messages.isEmpty()) return this
        val updated = (rows + messages).associateBy(Message::id).values.sortedBy(Message::id)
        return History(updated, if (fetched) maxOf(afterId, messages.maxOf(Message::id)) else afterId)
    }

    fun waitingForReply(myId: String, now: Long): Boolean {
        val recent = rows.filter { now - it.time < 7 * DAY_MS }
        return recent.isNotEmpty() && recent.all { it.sender == myId }
    }

    // The latest 100 group messages form an authoritative window. Preserve history
    // before that window and anything the server has aged out after seven days.
    fun retracted(latest: List<Message>, now: Long): Set<Long> {
        val ids = latest.mapTo(mutableSetOf(), Message::id)
        val first = if (latest.size >= 100) ids.min() else 0L
        return rows.asSequence().filter { it.id >= first && it.time > now - 7 * DAY_MS && it.id !in ids }
            .map(Message::id).toSet()
    }
}

internal class ChatHistory(context: Context, private val account: String) :
    SQLiteOpenHelper(context, "messages.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE messages (scope TEXT, id INTEGER, sender TEXT, name TEXT, role TEXT, " +
                "content TEXT, time INTEGER, PRIMARY KEY (scope,id))",
        )
        db.execSQL("CREATE TABLE cursors (scope TEXT PRIMARY KEY, afterId INTEGER)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun Cursor.messageAt(index: Int) =
        Message(getLong(index), getString(index + 1), getString(index + 2), getString(index + 3), getString(index + 4), getLong(index + 5))

    suspend fun latest() = withContext(Dispatchers.IO) {
        val prefix = "$account:"
        // SQLite picks the row containing the sole MAX() for each unique conversation.
        readableDatabase.rawQuery(
            "SELECT scope,MAX(id),sender,name,role,content,time FROM messages " +
                "WHERE substr(scope,1,length(?))=? GROUP BY scope",
            arrayOf(prefix, prefix),
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getString(0).removePrefix(prefix), cursor.messageAt(1))
            }
        }
    }

    suspend fun read(key: String) = withContext(Dispatchers.IO) {
        val scope = arrayOf("$account:$key")
        val db = readableDatabase
        val rows = db.rawQuery(
            "SELECT id,sender,name,role,content,time FROM messages WHERE scope=? ORDER BY id", scope,
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.messageAt(0)) } }
        val cursor = db.rawQuery("SELECT afterId FROM cursors WHERE scope=?", scope).use {
            if (it.moveToNext()) it.getLong(0) else 0
        }
        History(rows, cursor)
    }

    suspend fun save(key: String, messages: List<Message>, cursor: Long?, removed: Set<Long>) = withContext(Dispatchers.IO) {
        val scope = "$account:$key"
        writableDatabase.transaction {
            removed.forEach { delete("messages", "scope=? AND id=?", arrayOf(scope, it.toString())) }
            messages.forEach {
                execSQL("INSERT OR REPLACE INTO messages VALUES(?,?,?,?,?,?,?)",
                    arrayOf<Any>(scope, it.id, it.sender, it.name, it.role, it.content, it.time))
            }
            if (cursor != null) execSQL("INSERT OR REPLACE INTO cursors VALUES(?,?)", arrayOf<Any>(scope, cursor))
        }
    }
}
