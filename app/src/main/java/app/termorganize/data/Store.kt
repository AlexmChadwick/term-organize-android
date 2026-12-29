// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import android.content.Context
import android.util.AtomicFile
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import app.termorganize.core.model.AppJson
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.widget.WidgetScheduleData
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@Entity(tableName = "user_document")
data class UserRow(@PrimaryKey val id: Int = 1, val json: String)

@Dao
interface UserDao {
    @Query("SELECT * FROM user_document WHERE id = 1")
    suspend fun get(): UserRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: UserRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfMissing(row: UserRow): Long

    @Query("UPDATE user_document SET json = :next WHERE id = 1 AND json = :expected")
    suspend fun updateIfUnchanged(expected: String, next: String): Int
}

/** Writes [next] only while the stored document is still [expected], or still missing when that is null. */
suspend fun UserDao.replaceIfUnchanged(expected: String?, next: String): Boolean =
    if (expected == null) insertIfMissing(UserRow(json = next)) != -1L
    else updateIfUnchanged(expected, next) == 1

@Database(entities = [UserRow::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao

    companion object {
        fun create(context: Context): AppDatabase {
            val name = System.getProperty("termorganize.dbname") ?: "term-organize.db"
            return Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        }
    }
}

object WidgetFiles {
    private const val NAME = "widget-schedule.json"

    fun save(context: Context, data: WidgetScheduleData?) {
        val file = File(context.filesDir, NAME)
        if (data == null) {
            file.delete()
            return
        }
        file.writeText(AppJson.user.encodeToString(WidgetScheduleData.serializer(), data))
    }

    fun load(context: Context): WidgetScheduleData? = runCatching {
        val file = File(context.filesDir, NAME)
        if (!file.exists()) null else AppJson.user.decodeFromString(WidgetScheduleData.serializer(), file.readText())
    }.getOrNull()
}

/** Private copies of saved documents that could not be read in full, kept before anything replaces them. */
object UserRecovery {
    fun directory(context: Context) = File(context.filesDir, "user-recovery")

    /** Throws [IOException] when the copy cannot be written. */
    fun keep(context: Context, json: String) {
        val bytes = json.toByteArray()
        val name = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val directory = directory(context)
        val target = File(directory, "$name.json")
        if (target.exists()) return
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the recovery folder")
        val file = AtomicFile(target)
        val output = file.startWrite()
        try {
            output.write(bytes)
        } catch (error: IOException) {
            file.failWrite(output)
            throw error
        }
        file.finishWrite(output)
        // finishWrite logs a failed rename instead of throwing.
        if (!target.exists()) throw IOException("Could not keep the original document")
    }
}

object UserBackup {
    fun encode(data: UserData) = UserJson.encode(data)
    fun decode(text: String) = UserJson.decode(text)

    /**
     * Null unless [text] is a whole, fully readable export. Every version of the app has written all of
     * [backupFields], so a file without one of them is not a backup, even if another field name matches.
     */
    fun decodeForImport(text: String): UserData? = try {
        val root = AppJson.user.parseToJsonElement(text) as? JsonObject
        if (root != null && root.keys.containsAll(backupFields)) UserJson.decodeStrict(root) else null
    } catch (_: IllegalArgumentException) {
        null
    }

    private val backupFields = setOf(
        "version", "preferences", "saved", "recents", "plans", "watchlist", "searchHistory", "degreePlans",
    )
}
