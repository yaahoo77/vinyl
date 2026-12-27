package pl.winyl.core.listening

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SyntheticSong
import pl.winyl.core.session.noNetwork

class FollowerTest {
    private fun room(echoDb: Double?, seed: Long = 1, chunk: Int = CHUNK) =
        Room(records, shelf, echoDb, seed = seed, chunk = chunk)

    /** Igła opada w [second] sekundzie strony, a Spotify gra z płytą od [listening] sekund. */
    private fun Room.following(record: Int = 0, second: Double = 5.0, listening: Double = 40.0) = apply {
        drop(record, second)
        assertTrue("start: $this", (until(60.0) { spotify.isPlaying } ?: 99.0) < 25)
        play(listening)
        assertEquals("$this", FollowStatus.Following, follower.status)
        assertInSync()
    }

    private fun Room.assertInSync(limit: Double = 3.0) {
        val offset = offset ?: error("Spotify nie gra tego, co płyta: $this")
        assertTrue("różnica $offset s: $this", abs(offset) < limit)
    }

    private fun Room.assertBackInSync(within: Double) {
        val isBack = until(within) { follower.status == FollowStatus.Following && abs(offset ?: 99.0) < 3 }
        assertTrue("$this", isBack != null)
        play(10.0)
        assertInSync()
        assertEquals("$this", FollowStatus.Following, follower.status)
    }

    /** Spotify milknie najpóźniej po [within] s i samo już nie rusza. */
    private fun Room.assertStops(within: Double) {
        assertTrue("$this", until(within) { !spotify.isPlaying } != null)
        play(15.0)
        val before = actions.size
        play(90.0)
        assertEquals("$this", before, actions.size)
        assertEquals("$this", FollowStatus.Waiting, follower.status)
    }

    private val Room.pauses get() = actions.count { it.what == "Pause" }
    private fun Room.waited() = statuses.dropWhile { it.what != "Following" }.any { it.what == "Waiting" }

    @Test
    fun `cala strona gra rowno z plyta, a Spotify milknie najwyzej raz na piec minut na kilka sekund`() {
        for (echoDb in listOf(null, -6.0, 0.0, 6.0)) {
            val room = room(echoDb).following(LONG, 0.5)
            val from = room.second
            val audible = room.audibleSeconds
            while (room.needleSecond < records[LONG].seconds - 5) {
                room.play(1.0)
                room.offset?.let { assertTrue("różnica $it s: $room", abs(it) < 3) }
            }
            assertTrue("$room", room.pauses <= 1)
            val silence = room.second - from - (room.audibleSeconds - audible)
            assertTrue("cisza $silence s: $room", silence < 11)
            assertTrue("$room", !room.waited())

            val before = room.actions.size
            room.play(120.0)
            assertEquals("po końcu strony: $room", before, room.actions.size)
            assertEquals("$room", FollowStatus.Waiting, room.follower.status)
        }
    }

    @Test
    fun `podniesiona igla zatrzymuje Spotify mimo echa`() {
        for (echoDb in listOf(null, -20.0, -12.0, -6.0)) {
            room(echoDb).following(listening = 70.0).run {
                lift()
                assertStops(within = 40.0)
            }
        }
        // Echa głośniejszego od płyty nie da się od niej odróżnić, dopóki Spotify na chwilę nie zamilknie.
        for (echoDb in listOf(0.0, 6.0, 12.0)) {
            room(echoDb).following(LONG, listening = 30.0).run {
                lift()
                assertStops(within = 5 * 60.0)
            }
        }
    }

    @Test
    fun `igla podniesiona tuz przed startem Spotify nie zostawia samego echa`() {
        val room = room(6.0)
        room.drop(0, 5.0)
        room.until(60.0) { actions.isNotEmpty() }
        room.play(0.5)
        room.lift()
        assertTrue("$room", room.until(30.0) { spotify.isPlaying } != null)
        room.assertStops(within = 10.0)
    }

    @Test
    fun `po odwroceniu plyty Spotify gra druga strone`() {
        for (echoDb in listOf(null, 0.0)) {
            val room = room(echoDb).following(0, records[0].seconds - 60)
            room.play(30.0)
            room.lift()
            room.play(25.0)
            assertEquals("$room", FollowStatus.Waiting, room.follower.status)
            room.drop(1)
            room.assertBackInSync(within = 30.0)
        }
    }

    @Test
    fun `szybko zmieniona plyta jest wykryta najpozniej przy nastepnym sprawdzeniu`() {
        for (echoDb in listOf(null, -6.0, 0.0)) {
            val room = room(echoDb).following()
            room.lift()
            room.play(9.0)
            room.drop(1)
            room.assertBackInSync(within = 90.0)
        }
    }

    @Test
    fun `nieznana plyta zatrzymuje Spotify, a znana po niej znow je puszcza`() {
        for (echoDb in listOf(null, -6.0)) {
            val room = room(echoDb, BESIDE).following()
            room.lift()
            room.play(9.0)
            room.drop(STRANGER)
            assertTrue("$room", room.until(150.0) { !spotify.isPlaying } != null)
            assertTrue("$room", room.until(70.0) { follower.status == FollowStatus.Unknown } != null)
            room.play(40.0)
            assertEquals("bez ciszy nic się nie zmienia: $room", FollowStatus.Unknown, room.follower.status)
            room.lift()
            room.play(15.0)
            assertEquals("$room", FollowStatus.Waiting, room.follower.status)
            room.drop(1)
            room.assertBackInSync(within = 30.0)
        }
    }

    @Test
    fun `echo zdradza sie miejscem innym niz igla, gdy glosnosc sie nie zmienia`() {
        val delays = (1L..8L).map { seed ->
            val room = room(-3.0, seed).following(LONG, listening = 60.0)
            room.lift()
            room.play(4.0)
            room.drop(STRANGER)
            room.until(5 * 60.0) { !spotify.isPlaying } ?: error("$room")
        }
        // W pozostałych Spotify trafiło w płytę co do 0,3 s i rozstrzyga dopiero próba po 5 min.
        assertTrue("$delays", delays.count { it < 60 } >= 5)
    }

    @Test
    fun `przeskok igly o 30 s jest poprawiony, a o 6 s nie`() {
        for (echoDb in listOf(null, -6.0, 0.0)) {
            val room = room(echoDb, BESIDE).following()
            room.skip(30.0)
            room.assertBackInSync(within = 90.0)
        }
        val room = room(null).following()
        room.skip(6.0)
        room.play(150.0)
        assertEquals("$room", 1, room.actions.size)
    }

    @Test
    fun `plyta szybsza i wolniejsza o 2 procent zostaje blizej niz 10 s`() {
        for (speed in listOf(0.98, 1.02)) {
            val room = room(-6.0).apply { this.speed = speed }.following(LONG)
            while (room.needleSecond < records[LONG].seconds - 5) {
                room.play(1.0)
                room.offset?.let { assertTrue("różnica $it s: $room", abs(it) < 10) }
            }
            assertTrue("$room", room.pauses <= 2)
        }
    }

    @Test
    fun `przerwa miedzy utworami nic nie zmienia, a cichy fragment to najwyzej krotka proba`() {
        for (echoDb in listOf(null, -6.0, 6.0)) {
            val gap = room(echoDb).following(0, records[0].starts[1] - 45)
            gap.play(60.0)
            assertEquals("$gap", 1, gap.actions.size)

            val room = room(echoDb).following(QUIET, 5.0)
            room.play(90.0)
            assertTrue("$room", room.pauses <= 2)
            assertTrue("$room", !room.waited())
            room.assertInSync()
        }
    }

    @Test
    fun `glosna rozmowa najwyzej na chwile zatrzymuje Spotify`() {
        for (echoDb in listOf(null, 0.0)) {
            val room = room(echoDb).following()
            room.talkDb = 3.0
            room.play(90.0)
            room.talkDb = null
            room.assertBackInSync(within = 60.0)
        }
    }

    @Test
    fun `powtorzony refren nie przestawia Spotify`() {
        for (echoDb in listOf(null, 0.0)) {
            val room = room(echoDb).following(CHORUS)
            while (room.needleSecond < records[CHORUS].seconds - 5) {
                room.play(1.0)
                room.offset?.let { assertTrue("różnica $it s: $room", abs(it) < 3) }
            }
            assertTrue("$room", room.pauses <= 1)
        }
    }

    @Test
    fun `pauza uzytkownika trwa, dopoki sam jej nie skonczy, a potem Spotify dogania plyte`() {
        for (echoDb in listOf(null, 0.0)) {
            val room = room(echoDb).following()
            room.userPauses()
            room.play(40.0)
            assertEquals("$room", 1, room.actions.size)
            room.userResumes()
            room.assertBackInSync(within = 30.0)
        }
        val room = room(null).following()
        room.userPauses()
        assertEquals("$room", 15 * 60.0, room.until(1000.0) { isOver }!!, 5.0)
    }

    @Test
    fun `synchronizacja na zadanie nie czeka na 10 s roznicy`() {
        for (echoDb in listOf(null, 6.0)) {
            val room = room(echoDb).following()
            room.skip(6.0)
            room.follower.resync()
            room.assertBackInSync(within = 20.0)
            assertEquals("$room", 1, room.pauses)
        }
    }

    @Test
    fun `synchronizacja w czasie pauzy uzytkownika czeka na wznowienie, a przy nieznanej plycie szuka od nowa`() {
        val held = room(null).following()
        held.userPauses()
        held.follower.resync()
        held.play(20.0)
        assertEquals("$held", 1, held.actions.size)
        held.userResumes()
        held.assertBackInSync(within = 30.0)

        val room = room(null)
        room.drop(STRANGER)
        assertTrue("$room", room.until(60.0) { follower.status == FollowStatus.Unknown } != null)
        room.follower.resync()
        room.play(1.0)
        assertEquals("$room", FollowStatus.Checking, room.follower.status)
        assertTrue("$room", room.until(60.0) { follower.status == FollowStatus.Unknown } != null)
    }

    @Test
    fun `synchronizacja przy podniesionej igle zatrzymuje Spotify`() {
        val room = room(6.0).following()
        room.lift()
        room.follower.resync()
        room.assertStops(within = 5.0)
    }

    @Test
    fun `bez sieci nic sie nie dzieje, a po jej powrocie Spotify dogania plyte`() {
        val room = room(-6.0).following(LONG)
        room.spotify.commandError = { noNetwork() }
        room.spotify.readError = noNetwork()
        room.follower.resync()
        room.play(120.0)
        assertTrue("$room", room.pauses <= 2)
        room.spotify.commandError = { null }
        room.spotify.readError = null
        room.assertBackInSync(within = 60.0)
    }

    @Test
    fun `sesje konczy 15 min ciszy, a przed pierwszym rozpoznaniem 5 min`() {
        val room = room(null).following()
        room.lift()
        assertEquals("$room", 15 * 60.0, room.until(1000.0) { isOver }!!, 5.0)
        assertEquals("End", room.actions.last().what)

        assertEquals(5 * 60.0, room(null).until(400.0) { isOver }!!, 2.0)
    }

    @Test
    fun `wielkosc porcji nie zmienia zachowania`() {
        for (chunk in listOf(300, SAMPLE_RATE)) {
            val room = room(-6.0, chunk = chunk).following()
            room.skip(30.0)
            room.assertBackInSync(within = 110.0)
            room.lift()
            room.assertStops(within = 45.0)
        }
    }

    /** Follower bez sesji: [place] mówi, co robi Spotify na końcu każdej porcji po 1 s. */
    private fun Follower.hear(audio: FloatArray, place: (Int) -> SpotifyPlace): List<Pair<Int, FollowAction>> =
        audio.chunks(SAMPLE_RATE).toList().mapIndexedNotNull { i, part -> add(part, place(i))?.let { i to it } }

    @Test
    fun `gdy polecenie jest w drodze, nic nie wynika z tego, co slychac`() {
        val music = records[1].fromTurntable.copyOf(140 * SAMPLE_RATE)
        assertEquals(emptyList<Any>(), Follower(shelf).hear(music) { SpotifyPlace.Changing })
    }

    @Test
    fun `pauza, ktora nie zadzialala, jest ponawiana co 10 s`() {
        val follower = Follower(shelf)
        val music = records[0].fromTurntable
        val start = follower.hear(music.copyOf(20 * SAMPLE_RATE)) { SpotifyPlace.Silent }.single()
        assertEquals(0L, (start.second as FollowAction.Play).sideId)
        val silence = surface(60.0)
        val pauses = follower.hear(silence) { SpotifyPlace.Playing(0, 20_000L + 1000 * it) }
        assertTrue("$pauses", pauses.all { it.second == FollowAction.Pause })
        assertEquals("$pauses", listOf(10, 10, 10), pauses.map { it.first }.zipWithNext { a, b -> b - a }.take(3))
    }

    @Test
    fun `gdy Spotify nie rusza, to samo miejsce jest puszczane najwyzej raz na minute`() {
        val follower = Follower(shelf)
        val plays = follower.hear(records[LONG].fromTurntable.copyOf(250 * SAMPLE_RATE)) { SpotifyPlace.Silent }
        assertTrue("$plays", plays.all { it.second is FollowAction.Play } && plays.size in 3..4)
        assertTrue("$plays", plays.zipWithNext { a, b -> b.first - a.first }.all { it >= 60 })
    }

    @Test
    fun `gdy Spotify nie moze dogonic plyty, milknie najwyzej raz na minute`() {
        val follower = Follower(shelf)
        val audio = records[LONG].fromTurntable.copyOf(250 * SAMPLE_RATE)
        val pauses = mutableListOf<Int>()
        var playingSince: Int? = null
        audio.chunks(SAMPLE_RATE).forEachIndexed { i, part ->
            val isPlaying = playingSince.let { it != null && i > it + 2 }
            // Zawsze 20 s przed igłą, jak przy utworze na płycie dłuższym niż w Spotify.
            val place = if (isPlaying) SpotifyPlace.Playing(LONG.toLong(), 20_000L + 1000 * i) else SpotifyPlace.Silent
            when (follower.add(part, place)) {
                is FollowAction.Play -> playingSince = i
                FollowAction.Pause -> {
                    pauses += i
                    playingSince = null
                }
                else -> Unit
            }
        }
        assertTrue("$pauses", pauses.size in 2..4)
        assertTrue("$pauses", pauses.zipWithNext { a, b -> b - a }.all { it >= 60 })
    }

    @Test
    fun `nieznana muzyka nie trzyma mikrofonu dluzej niz 45 min`() {
        val follower = Follower(FingerprintIndex())
        val song = SyntheticSong(909, 60.0).render()
        var minutes = 0
        while (follower.hear(song) { SpotifyPlace.Silent }.isEmpty()) minutes++
        assertEquals(FollowStatus.Unknown, follower.status)
        assertEquals(44, minutes)
    }

    private companion object {
        const val STRANGER = 2
        const val LONG = 3
        const val QUIET = 4
        const val CHORUS = 5

        /**
         * Przy tym ziarnie Spotify gra ok. 1 s obok płyty. Gdy trafi co do 0,3 s, a jest równie głośne, zmianę widać
         * często dopiero w próbie po 5 min.
         */
        const val BESIDE = 2L

        val records = listOf(
            Record(0, Vinyl(1, 70.0, 80.0, 60.0)),
            Record(1, Vinyl(2, 75.0, 65.0)),
            Record(2, Vinyl(77, 110.0, 60.0)),
            Record(3, Vinyl(31, 150.0, 140.0, 125.0)),
            // Pół minuty 23 dB cichsze od reszty.
            Record(4, Vinyl(5, 150.0)) { side ->
                FloatArray(side.size) { if (it / SAMPLE_RATE in 60 until 90) side[it] * 0.07f else side[it] }
            },
            // Fragment 30-70 s wraca próbka w próbkę od 120 s.
            Record(5, Vinyl(6, 200.0)) { side ->
                side.copyOf().also { side.copyInto(it, 120 * SAMPLE_RATE, 30 * SAMPLE_RATE, 70 * SAMPLE_RATE) }
            },
        )
        val shelf = FingerprintIndex().apply {
            for (record in records) if (record.id != STRANGER.toLong()) put(record.id, record.fingerprint)
        }
    }
}
