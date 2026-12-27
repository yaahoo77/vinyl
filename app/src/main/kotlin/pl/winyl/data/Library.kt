package pl.winyl.data

import androidx.room.withTransaction
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.Track
import pl.winyl.core.archive.ArchiveWriter
import pl.winyl.core.archive.ArchivedPlay
import pl.winyl.core.archive.ArchivedRecord
import pl.winyl.core.archive.ArchivedSide
import pl.winyl.core.archive.readArchive
import pl.winyl.core.audio.Fingerprint
import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.Gap
import pl.winyl.core.audio.trackStarts
import pl.winyl.core.listening.LearnedSide
import pl.winyl.core.session.SidePlan

data class Play(val id: Long, val side: Char, val atMs: Long)

/**
 * Płyta z kolekcji. [plan] ma co najmniej jedną stronę, [plays] są od najnowszego.
 * [learned]: początki utworów nauczonych stron, w ms od początku nauki.
 */
data class Record(
    val album: Album,
    val plan: SidePlan,
    val addedAtMs: Long,
    val plays: List<Play>,
    val learned: Map<Char, List<Long>> = emptyMap(),
) {
    val sides: List<Side> = plan.sides
}

/** Wszystkie nauczone strony gotowe do rozpoznawania. Numer strony w [index] to jej miejsce w [sides]. */
class KnownSides(val index: FingerprintIndex, val sides: List<KnownSide>)

data class KnownSide(val albumId: String, val letter: Char)

class Library(private val db: WinylDb, private val nowMs: () -> Long = System::currentTimeMillis) {
    private val dao = db.library()

    val records: Flow<List<Record>> = dao.albums().distinctUntilChanged().map { rows -> rows.map { it.toRecord() } }

    /** Null, gdy płyty nie ma w kolekcji. */
    fun record(albumId: String): Flow<Record?> = records.map { all -> all.find { it.album.id == albumId } }

    /**
     * Zapisana już płyta zachowuje datę dodania, historię i naukę. Odcisk opisuje to, co jest na płycie, a nie podział,
     * więc po poprawieniu podziału wystarczy wyliczyć od nowa początki utworów.
     */
    suspend fun save(album: Album, plan: SidePlan) = db.withTransaction {
        val old = dao.album(album.id)?.toRecord()
        dao.replaceTracks(album, plan, old?.addedAtMs ?: nowMs())
        for (letter in old?.learned.orEmpty().keys) {
            val side = plan.sides.find { it.letter == letter }
            when {
                side == null -> dao.deleteLearnedSide(album.id, letter.toString())
                side != old?.sides?.find { it.letter == letter } -> resetTrackStarts(album.id, side)
            }
        }
    }

    suspend fun delete(albumId: String) = dao.deleteAlbum(albumId)

    suspend fun addPlay(album: Album, side: Side) = dao.addPlay(album.id, side.letter.toString(), nowMs())

    /** Zwraca false, gdy strony nie ma już w kolekcji: płytę można usunąć albo podzielić inaczej w trakcie nauki. */
    suspend fun saveLearned(albumId: String, learned: Side, result: LearnedSide): Boolean = db.withTransaction {
        val side = dao.album(albumId)?.toRecord()?.sides?.find { it.letter == learned.letter }
        if (side != null) {
            dao.saveLearnedSide(result.toEntity(albumId, side.letter, nowMs()))
            if (side != learned) resetTrackStarts(albumId, side)
        }
        side != null
    }

    suspend fun setTrackStarts(albumId: String, letter: Char, startsMs: List<Long>) =
        dao.setTrackStarts(albumId, letter.toString(), startsMs.joinToString(","))

    /** Początki utworów wyliczone z przerw na płycie, bez ręcznych poprawek. */
    suspend fun computedTrackStarts(albumId: String, side: Side): List<Long>? {
        val gaps = dao.learnedSide(albumId, side.letter.toString())?.gaps ?: return null
        return trackStarts(side.tracks.map { it.durationMs }, gaps.toGaps())
    }

    suspend fun knownSides(): KnownSides {
        val index = FingerprintIndex()
        val sides = dao.learnedRows().map { KnownSide(it.albumId, it.side.single()) }
        sides.forEachIndexed { id, side ->
            dao.learnedSide(side.albumId, side.letter.toString())?.let { index.put(id.toLong(), it.fingerprint()) }
        }
        return KnownSides(index, sides)
    }

    /** Zwraca liczbę płyt. */
    suspend fun exportTo(out: OutputStream): Int {
        val records = records.first()
        ArchiveWriter(out).use { writer ->
            for (record in records) {
                val learned = record.learned.keys.mapNotNull { dao.learnedSide(record.album.id, it.toString()) }
                writer.add(
                    ArchivedRecord(
                        album = record.album,
                        letters = record.plan.letters,
                        addedAtMs = record.addedAtMs,
                        plays = record.plays.map { ArchivedPlay(it.side, it.atMs) },
                        learned = learned.map { ArchivedSide(it.side.single(), it.learnedAtMs, it.toLearnedSide()) },
                    ),
                )
            }
        }
        return records.size
    }

    /** Zastępuje te same płyty i zwraca liczbę płyt z pliku. Uszkodzony plik nie zmienia niczego. */
    suspend fun importFrom(input: InputStream): Int = db.withTransaction {
        var count = 0
        for (record in readArchive(input)) {
            val album = record.album
            dao.deleteAlbum(album.id)
            dao.replaceTracks(album, SidePlan(album.tracks, record.letters), record.addedAtMs)
            dao.insertPlays(record.plays.map { PlayEntity(0, album.id, it.side.toString(), it.atMs) })
            record.learned.forEach { dao.saveLearnedSide(it.side.toEntity(album.id, it.letter, it.learnedAtMs)) }
            count++
        }
        count
    }

    private suspend fun resetTrackStarts(albumId: String, side: Side) {
        computedTrackStarts(albumId, side)?.let { setTrackStarts(albumId, side.letter, it) }
    }

    private suspend fun LibraryDao.replaceTracks(album: Album, plan: SidePlan, addedAtMs: Long) {
        upsertAlbum(AlbumEntity(album.id, album.uri, album.title, album.artist, album.year, album.coverUrl, addedAtMs))
        deleteTracks(album.id)
        insertTracks(
            plan.tracks.mapIndexed { index, track ->
                TrackEntity(album.id, index, track.uri, track.title, track.durationMs, plan.letters[index].toString())
            },
        )
    }

    private fun AlbumWithTracks.toRecord(): Record {
        val ordered = tracks.sortedBy { it.position }
        val coreTracks = ordered.map { Track(it.uri, it.title, it.durationMs) }
        return Record(
            album = Album(album.id, album.uri, album.title, album.artist, album.year, album.coverUrl, coreTracks),
            plan = SidePlan(coreTracks, ordered.map { it.side.single() }),
            addedAtMs = album.addedAtMs,
            plays = plays.sortedByDescending { it.playedAtMs }.map { Play(it.id, it.side.single(), it.playedAtMs) },
            learned = learned.associate { it.side.single() to it.trackStarts.toTimes() }.toSortedMap(),
        )
    }
}

private fun LearnedSide.toEntity(albumId: String, letter: Char, learnedAtMs: Long) = LearnedSideEntity(
    albumId = albumId,
    side = letter.toString(),
    hashes = fingerprint.hashes.toBytes(),
    frames = fingerprint.frames.toBytes(),
    gaps = gaps.flatMap { listOf(it.startMs, it.endMs) }.joinToString(","),
    trackStarts = trackStartsMs.joinToString(","),
    learnedAtMs = learnedAtMs,
)

private fun LearnedSideEntity.toLearnedSide() = LearnedSide(fingerprint(), gaps.toGaps(), trackStarts.toTimes())

private fun LearnedSideEntity.fingerprint() = Fingerprint(hashes.toInts(), frames.toInts())

private fun String.toTimes(): List<Long> = if (isEmpty()) emptyList() else split(',').map { it.toLong() }

private fun String.toGaps(): List<Gap> = toTimes().chunked(2) { (start, end) -> Gap(start, end) }

private fun IntArray.toBytes(): ByteArray =
    ByteBuffer.allocate(size * Int.SIZE_BYTES).also { it.asIntBuffer().put(this) }.array()

private fun ByteArray.toInts(): IntArray =
    IntArray(size / Int.SIZE_BYTES).also { ByteBuffer.wrap(this).asIntBuffer().get(it) }
