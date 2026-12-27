package pl.winyl.data

import androidx.room.AutoMigration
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

/** Odcisk to dwie równoległe tablice Int zapisane jako bajty. Czasy w [gaps] i [trackStarts] są w ms, po przecinku. */
@Entity(
    tableName = "learned_sides",
    primaryKeys = ["albumId", "side"],
    foreignKeys = [
        ForeignKey(
            entity = AlbumEntity::class,
            parentColumns = ["id"],
            childColumns = ["albumId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
class LearnedSideEntity(
    val albumId: String,
    val side: String,
    val hashes: ByteArray,
    val frames: ByteArray,
    val gaps: String,
    val trackStarts: String,
    val learnedAtMs: Long,
)

/** Bez odcisku, który ma ok. 0,6 MB na stronę i na ekranach jest niepotrzebny. */
data class LearnedSideRow(val albumId: String, val side: String, val trackStarts: String)

data class AlbumWithTracks(
    @Embedded val album: AlbumEntity,
    @Relation(parentColumn = "id", entityColumn = "albumId") val tracks: List<TrackEntity>,
    @Relation(parentColumn = "id", entityColumn = "albumId") val plays: List<PlayEntity>,
    @Relation(
        parentColumn = "id",
        entityColumn = "albumId",
        entity = LearnedSideEntity::class,
        projection = ["albumId", "side", "trackStarts"],
    )
    val learned: List<LearnedSideRow>,
)

@Dao
interface LibraryDao {
    @Transaction
    @Query("SELECT * FROM albums")
    fun albums(): Flow<List<AlbumWithTracks>>

    @Transaction
    @Query("SELECT * FROM albums WHERE id = :albumId")
    suspend fun album(albumId: String): AlbumWithTracks?

    @Upsert
    suspend fun upsertAlbum(album: AlbumEntity)

    @Query("DELETE FROM tracks WHERE albumId = :albumId")
    suspend fun deleteTracks(albumId: String)

    @Insert
    suspend fun insertTracks(tracks: List<TrackEntity>)

    @Query("DELETE FROM albums WHERE id = :albumId")
    suspend fun deleteAlbum(albumId: String)

    /** Płytę można usunąć w trakcie słuchania; wtedy nie ma do czego dopisać odsłuchu. */
    @Query(
        "INSERT INTO plays (albumId, side, playedAtMs) " +
            "SELECT id, :side, :playedAtMs FROM albums WHERE id = :albumId",
    )
    suspend fun addPlay(albumId: String, side: String, playedAtMs: Long)

    @Insert
    suspend fun insertPlays(plays: List<PlayEntity>)

    @Query("SELECT albumId, side, trackStarts FROM learned_sides")
    suspend fun learnedRows(): List<LearnedSideRow>

    @Query("SELECT * FROM learned_sides WHERE albumId = :albumId AND side = :side")
    suspend fun learnedSide(albumId: String, side: String): LearnedSideEntity?

    @Upsert
    suspend fun saveLearnedSide(side: LearnedSideEntity)

    @Query("UPDATE learned_sides SET trackStarts = :trackStarts WHERE albumId = :albumId AND side = :side")
    suspend fun setTrackStarts(albumId: String, side: String, trackStarts: String)

    @Query("DELETE FROM learned_sides WHERE albumId = :albumId AND side = :side")
    suspend fun deleteLearnedSide(albumId: String, side: String)
}

@Database(
    entities = [AlbumEntity::class, TrackEntity::class, PlayEntity::class, LearnedSideEntity::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class WinylDb : RoomDatabase() {
    abstract fun library(): LibraryDao
}
