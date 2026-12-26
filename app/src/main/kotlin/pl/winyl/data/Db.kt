package pl.winyl.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "albums")
data class AlbumEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val year: String?,
    val coverUrl: String?,
    val addedAtMs: Long,
)

/** Strona płyty to utwory z tą samą literą [side], w kolejności [position]. */
@Entity(
    tableName = "tracks",
    primaryKeys = ["albumId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = AlbumEntity::class,
            parentColumns = ["id"],
            childColumns = ["albumId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TrackEntity(
    val albumId: String,
    val position: Int,
    val uri: String,
    val title: String,
    val durationMs: Long,
    val side: String,
)

@Entity(
    tableName = "plays",
    foreignKeys = [
        ForeignKey(
            entity = AlbumEntity::class,
            parentColumns = ["id"],
            childColumns = ["albumId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("albumId")],
)
data class PlayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val albumId: String,
    val side: String,
    val playedAtMs: Long,
)

data class AlbumWithTracks(
    @Embedded val album: AlbumEntity,
    @Relation(parentColumn = "id", entityColumn = "albumId") val tracks: List<TrackEntity>,
    @Relation(parentColumn = "id", entityColumn = "albumId") val plays: List<PlayEntity>,
)

@Dao
interface LibraryDao {
    @Transaction
    @Query("SELECT * FROM albums")
    fun albums(): Flow<List<AlbumWithTracks>>

    @Query("SELECT addedAtMs FROM albums WHERE id = :albumId")
    suspend fun addedAt(albumId: String): Long?

    @Upsert
    suspend fun upsertAlbum(album: AlbumEntity)

    @Query("DELETE FROM tracks WHERE albumId = :albumId")
    suspend fun deleteTracks(albumId: String)

    @Insert
    suspend fun insertTracks(tracks: List<TrackEntity>)

    /** Zapisana już płyta zachowuje datę dodania i historię. */
    @Transaction
    suspend fun save(album: AlbumEntity, tracks: List<TrackEntity>) {
        upsertAlbum(album.copy(addedAtMs = addedAt(album.id) ?: album.addedAtMs))
        deleteTracks(album.id)
        insertTracks(tracks)
    }

    @Query("DELETE FROM albums WHERE id = :albumId")
    suspend fun deleteAlbum(albumId: String)

    /** Płytę można usunąć w trakcie słuchania; wtedy nie ma do czego dopisać odsłuchu. */
    @Query(
        "INSERT INTO plays (albumId, side, playedAtMs) " +
            "SELECT id, :side, :playedAtMs FROM albums WHERE id = :albumId",
    )
    suspend fun addPlay(albumId: String, side: String, playedAtMs: Long)
}

@Database(entities = [AlbumEntity::class, TrackEntity::class, PlayEntity::class], version = 1)
abstract class WinylDb : RoomDatabase() {
    abstract fun library(): LibraryDao
}
