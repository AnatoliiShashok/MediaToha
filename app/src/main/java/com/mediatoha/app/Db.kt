package com.mediatoha.app

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "saved", primaryKeys = ["listName", "id"])
data class SavedTrack(
    val listName: String, val id: String, val title: String, val artist: String,
    val cover: String?, val dur: Long, val live: Boolean, val url: String?, val ts: Long
)

@Entity(tableName = "playlist")
data class PlaylistE(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(tableName = "playlist_track", primaryKeys = ["playlistId", "id"])
data class PlaylistTrack(
    val playlistId: Long, val id: String, val title: String, val artist: String,
    val cover: String?, val dur: Long, val live: Boolean, val url: String?, val ts: Long
)

fun Track.toSaved(list: String) = SavedTrack(list, id, title, artist, cover, durationSec, live, url, System.currentTimeMillis())
fun SavedTrack.toTrack() = Track(id, title, artist, cover, dur, live, url)
fun Track.toPT(pid: Long) = PlaylistTrack(pid, id, title, artist, cover, durationSec, live, url, System.currentTimeMillis())
fun PlaylistTrack.toTrack() = Track(id, title, artist, cover, dur, live, url)

@Dao
interface AppDao {
    @Query("SELECT * FROM saved WHERE listName = :l ORDER BY ts DESC LIMIT :n")
    fun observe(l: String, n: Int): Flow<List<SavedTrack>>

    @Query("SELECT * FROM saved WHERE listName = :l ORDER BY ts DESC LIMIT :n")
    suspend fun get(l: String, n: Int): List<SavedTrack>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(t: SavedTrack)

    @Query("DELETE FROM saved WHERE listName = :l AND id = :id")
    suspend fun remove(l: String, id: String)

    @Query("DELETE FROM saved WHERE listName = :l")
    suspend fun clearList(l: String)

    @Query("DELETE FROM saved WHERE listName = 'hist' AND id NOT IN (SELECT id FROM saved WHERE listName = 'hist' ORDER BY ts DESC LIMIT 100)")
    suspend fun pruneHistory()

    @Query("SELECT * FROM playlist ORDER BY id DESC")
    fun playlists(): Flow<List<PlaylistE>>

    @Insert
    suspend fun addPlaylist(p: PlaylistE): Long

    @Query("DELETE FROM playlist WHERE id = :id")
    suspend fun delPlaylist(id: Long)

    @Query("DELETE FROM playlist_track WHERE playlistId = :id")
    suspend fun clearPlaylist(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addToPlaylist(t: PlaylistTrack)

    @Query("DELETE FROM playlist_track WHERE playlistId = :p AND id = :id")
    suspend fun removeFromPlaylist(p: Long, id: String)

    @Query("SELECT * FROM playlist_track WHERE playlistId = :id ORDER BY ts")
    fun observePlaylist(id: Long): Flow<List<PlaylistTrack>>

    @Query("SELECT * FROM playlist ORDER BY id")
    suspend fun allPlaylists(): List<PlaylistE>

    @Query("SELECT * FROM playlist_track WHERE playlistId = :id ORDER BY ts")
    suspend fun playlistTracksList(id: Long): List<PlaylistTrack>
}

@Database(entities = [SavedTrack::class, PlaylistE::class, PlaylistTrack::class], version = 1, exportSchema = true)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao
}

/**
 * When you change a table: bump `version` in @Database and add a Migration here.
 * Without it the app will refuse to open the old database (it never silently deletes favorites or playlists).
 */
val MIGRATIONS: Array<Migration> = arrayOf()

object Graph {
    @Volatile private var db: AppDb? = null
    fun db(c: Context): AppDb = db ?: synchronized(this) {
        db ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "mediatoha.db")
            .addMigrations(*MIGRATIONS)
            .build().also { db = it }
    }
}
