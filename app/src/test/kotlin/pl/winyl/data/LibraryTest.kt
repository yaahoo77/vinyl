package pl.winyl.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.core.archive.ArchiveDamaged
import pl.winyl.core.audio.Fingerprint
import pl.winyl.core.audio.Gap
import pl.winyl.core.audio.trackStarts
import pl.winyl.core.listening.LearnedSide
import pl.winyl.core.session.SidePlan

@RunWith(AndroidJUnit4::class)
class LibraryTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        WinylDb::class.java,
    ).build()
    private var now = 1_000L
    private val library = Library(db) { now }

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

    private fun learned(plan: SidePlan, letter: Char, vararg gaps: Gap): LearnedSide {
        val durations = plan.sides.first { it.letter == letter }.tracks.map { it.durationMs }
        val fingerprint = Fingerprint(intArrayOf(-5, 1, 7), intArrayOf(30, 10, 20))
        return LearnedSide(fingerprint, gaps.toList(), trackStarts(durations, gaps.toList()))
    }

    private suspend fun learn(plan: SidePlan, letter: Char, vararg gaps: Gap) =
        library.saveLearned(album.id, plan.sides.first { it.letter == letter }, learned(plan, letter, *gaps))

    @Test
    fun `nauczona strona wraca z bazy razem z odciskiem`() = runBlocking {
        library.save(album, plan)
        assertTrue(learn(plan, 'B', Gap(0, 5_000)))
        val starts = records().single().learned.getValue('B')
        assertEquals(plan.sides[1].tracks.size, starts.size)
        assertEquals(5_000L, starts.first())

        val known = library.knownSides()
        assertEquals(listOf(KnownSide(album.id, 'B')), known.sides)
        val stored = db.library().learnedSide(album.id, "B")!!
        assertEquals(3 * 4, stored.hashes.size)
    }

    @Test
    fun `zmiana podziału zachowuje naukę i wylicza początki od nowa`() = runBlocking {
        library.save(album, plan)
        learn(plan, 'A')
        learn(plan, 'B')
        val changed = plan.assign(plan.letters.lastIndexOf('A'), 'B')
        library.save(album, changed)
        val learned = records().single().learned
        assertEquals(changed.sides.map { it.tracks.size }, learned.values.map { it.size })
    }

    @Test
    fun `zmiana podziału nie rusza ręcznych poprawek stron, których nie dotyczy`() = runBlocking {
        val four = SidePlan(album.tracks, "AAABBBCCCDDD".toList())
        library.save(album, four)
        learn(four, 'A')
        library.setTrackStarts(album.id, 'A', listOf(1, 2, 3))
        library.save(album, four.assign(11, 'C'))
        assertEquals(listOf(1L, 2L, 3L), records().single().learned['A'])
        assertEquals(listOf(0L, 200_001L, 400_003L), library.computedTrackStarts(album.id, four.sides[0]))
    }

    @Test
    fun `strona usunięta z podziału traci naukę, a nauka usuniętej płyty jest pomijana`() = runBlocking {
        library.save(album, plan)
        learn(plan, 'B')
        library.save(album, SidePlan(album.tracks, album.tracks.map { 'A' }))
        assertTrue(records().single().learned.isEmpty())

        library.delete(album.id)
        assertFalse(learn(plan, 'A'))
    }

    @Test
    fun `kopia przywraca płyty, historię i naukę na pustym telefonie`() = runBlocking {
        library.save(album, plan)
        learn(plan, 'A', Gap(0, 3_000))
        library.addPlay(album, plan.sides[0])
        val before = records().single()
        val file = ByteArrayOutputStream()
        assertEquals(1, library.exportTo(file))

        library.delete(album.id)
        assertEquals(1, library.importFrom(file.toByteArray().inputStream()))
        val after = records().single()
        assertEquals(before.copy(plays = after.plays), after)
        assertEquals(before.plays.map { it.side to it.atMs }, after.plays.map { it.side to it.atMs })
        assertEquals(1, library.knownSides().sides.size)
    }

    @Test
    fun `uszkodzona kopia nie zmienia kolekcji`() = runBlocking {
        library.save(album, plan)
        library.save(album.copy(id = "a2"), plan)
        val file = ByteArrayOutputStream().also { library.exportTo(it) }.toByteArray()
        library.delete("a2")
        val before = records()

        val error = runCatching { library.importFrom(file.copyOf(file.size * 2 / 3).inputStream()) }.exceptionOrNull()
        assertTrue("$error", error is ArchiveDamaged)
        assertEquals(before, records())
    }
}
