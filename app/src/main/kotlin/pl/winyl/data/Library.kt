package pl.winyl.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.Track
import pl.winyl.core.session.SidePlan

data class Play(val id: Long, val side: Char, val atMs: Long)

/** Płyta z kolekcji. [plan] ma co najmniej jedną stronę, [plays] są od najnowszego. */
data class Record(val album: Album, val plan: SidePlan, val addedAtMs: Long, val plays: List<Play>) {
    val sides: List<Side> = plan.sides
}

class Library(private val dao: LibraryDao, private val nowMs: () -> Long = System::currentTimeMillis) {
    val records: Flow<List<Record>> = dao.albums().distinctUntilChanged().map { rows -> rows.map { it.toRecord() } }

    suspend fun save(album: Album, plan: SidePlan) = dao.save(
        AlbumEntity(album.id, album.uri, album.title, album.artist, album.year, album.coverUrl, addedAtMs = nowMs()),
        plan.tracks.mapIndexed { index, track ->
            TrackEntity(album.id, index, track.uri, track.title, track.durationMs, plan.letters[index].toString())
        },
    )

    suspend fun delete(albumId: String) = dao.deleteAlbum(albumId)

    suspend fun addPlay(album: Album, side: Side) = dao.addPlay(album.id, side.letter.toString(), nowMs())

    private fun AlbumWithTracks.toRecord(): Record {
        val ordered = tracks.sortedBy { it.position }
        val coreTracks = ordered.map { Track(it.uri, it.title, it.durationMs) }
        return Record(
            album = Album(album.id, album.uri, album.title, album.artist, album.year, album.coverUrl, coreTracks),
            plan = SidePlan(coreTracks, ordered.map { it.side.single() }),
            addedAtMs = album.addedAtMs,
            plays = plays.sortedByDescending { it.playedAtMs }.map { Play(it.id, it.side.single(), it.playedAtMs) },
        )
    }
}
