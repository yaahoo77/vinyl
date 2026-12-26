package pl.winyl.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.core.session.SidePlan

@RunWith(AndroidJUnit4::class)
class LibraryTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        WinylDb::class.java,
    ).build()
    private var now = 1_000L
    private val library = Library(db.library()) { now }

    private val album = Album(
        id = "a1",
        uri = "spotify:album:a1",
        title = "Płyta",
        artist = "Zespół",
        year = null,
        coverUrl = null,
        tracks = (1..12).map { Track("spotify:track:$it", "Utwór $it", 200_000L + it) },
    )
    private val plan = SidePlan.propose(album.tracks)

    @After
    fun close() = db.close()

    private fun records() = runBlocking { library.records.first() }

    @Test
    fun `zapisana płyta wraca z bazy bez zmian, także z ponad dziesięcioma utworami`() = runBlocking {
        library.save(album, plan)
        val record = records().single()
        assertEquals(album, record.album)
        assertEquals(plan, record.plan)
        assertEquals(1_000L, record.addedAtMs)
    }

    @Test
    fun `zmiana podziału zachowuje datę dodania i historię`() = runBlocking {
        library.save(album, plan)
        library.addPlay(album, plan.sides.first())
        now = 5_000
        val changed = plan.assign(0, 'B')
        library.save(album, changed)
        val record = records().single()
        assertEquals(changed, record.plan)
        assertEquals(1_000L, record.addedAtMs)
        assertEquals(1, record.plays.size)
    }

    @Test
    fun `odsłuchy są od najnowszego i pamiętają stronę`() = runBlocking {
        library.save(album, plan)
        library.addPlay(album, plan.sides[0])
        now = 2_000
        library.addPlay(album, plan.sides[1])
        assertEquals(listOf('B' to 2_000L, 'A' to 1_000L), records().single().plays.map { it.side to it.atMs })
    }

    @Test
    fun `usunięcie płyty usuwa utwory i historię, a późniejszy odsłuch jest pomijany`() = runBlocking {
        library.save(album, plan)
        library.addPlay(album, plan.sides[0])
        library.delete(album.id)
        library.addPlay(album, plan.sides[0])
        assertTrue(records().isEmpty())

        library.save(album, plan)
        assertTrue(records().single().plays.isEmpty())
    }
}
