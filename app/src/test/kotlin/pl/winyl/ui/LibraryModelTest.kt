package pl.winyl.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.core.session.SidePlan
import pl.winyl.data.Play
import pl.winyl.data.Record

class LibraryModelTest {
    private fun record(id: String, artist: String, addedAtMs: Long, vararg playsAtMs: Long): Record {
        val tracks = listOf(Track("t", "Utwór", 1_000))
        return Record(
            album = Album(id, "spotify:album:$id", "Tytuł $id", artist, null, null, tracks),
            plan = SidePlan.propose(tracks),
            addedAtMs = addedAtMs,
            plays = playsAtMs.map { Play(id = it, side = 'A', atMs = it) },
        )
    }

    private val records = listOf(
        record("1", "Zorza", addedAtMs = 1, 50, 10),
        record("2", "Łąka", addedAtMs = 3),
        record("3", "Lipiec", addedAtMs = 2, 40),
    )

    @Test
    fun `start pokazuje ostatnio grane bez płyt niesłuchanych`() {
        val ui = startUi(records, LoginUi(isLoggedIn = true))
        assertEquals(listOf("1", "3"), ui.recent.map { it.id })
        assertEquals(listOf("2", "3", "1"), ui.albums.map { it.id })
    }

    @Test
    fun `kolekcja jest po polsku alfabetyczna, a historia od najnowszych`() {
        val ui = collectionUi(records)
        assertEquals(listOf("Lipiec", "Łąka", "Zorza"), ui.albums.map { it.artist })
        assertEquals(listOf(50L, 40L, 10L), ui.history.map { it.playedAtMs })
        assertEquals(2, ui.albums.last().playCount)
    }
}
