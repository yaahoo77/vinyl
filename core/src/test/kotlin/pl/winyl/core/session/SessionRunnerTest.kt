package pl.winyl.core.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track

/** Całe scenariusze na udawanym Spotify i zegarze. */
class SessionRunnerTest {
    private val lower = Command.SetVolume(PHONE, QUIET)
    private val restore = Command.SetVolume(PHONE, USER_VOLUME)
    private val noShuffle = Command.DisableShuffle(PHONE)
    private val noRepeat = Command.DisableRepeat(PHONE)
    private val pause = Command.Pause(PHONE)
    private val resume = Command.Resume(PHONE)

    private fun playA(from: Int = 0, positionMs: Long = 0) =
        Command.Play(PHONE, SIDE_A.tracks.drop(from).map { it.uri }, positionMs)

    private fun Fixture.assertHandedOver(change: ManualChange) =
        assertEquals(SessionState.Ended(side(0), EndReason.HandedOver(change)), state)

    private fun Fixture.assertFailed(error: Class<out SpotifyException>) =
        assertEquals(error, ((state as SessionState.Ended).reason as EndReason.Failed).error.javaClass)

    /** Czas przelotu odpowiedzi jest nie do zmierzenia, więc postęp może się o niego różnić. */
    private fun Fixture.assertShowsRealProgress() =
        assertEquals(spotify.progressMs.toDouble(), active.positionAt(time.nowMs).positionMs.toDouble(), 100.0)

    // Start

    @Test
    fun `aktywne urzadzenie najpierw jest sciszane potem gra cala strona`() = with(Fixture()) {
        startSide()
        advance(0)
        assertEquals(Mode.STARTING, active.mode)
        advance(5_000)
        assertEquals(listOf(lower, playA()), commands)
        assertEquals(Mode.PLAYING, active.mode)
        assertEquals(QUIET, spotify.volumeOf(PHONE))
    }

    @Test
    fun `nieaktywne urzadzenie jest sciszane dopiero gdy zacznie grac`() = with(Fixture()) {
        spotify.userSwitchesTo(null)
        startSide()
        advance(5_000)
        assertEquals(listOf(playA(), lower), commands)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `start od utworu i miejsca w srodku strony gra do konca strony`() = with(Fixture()) {
        startSide(trackIndex = 1, positionMs = 90_000)
        advance(5_000)
        assertEquals(playA(from = 1, positionMs = 90_000), commands.last())
        assertEquals(1, active.positionAt(time.nowMs).trackIndex)
        advance(3 * MINUTE)
        assertEquals(2, active.positionAt(time.nowMs).trackIndex)
        assertShowsRealProgress()
    }

    @Test
    fun `nastepne polecenie czeka na potwierdzenie skutku poprzedniego`() = with(Fixture()) {
        spotify.reportLagMs = 3_000
        startSide()
        advance(3_000)
        assertEquals(listOf(lower), commands)
        advance(3_000)
        assertEquals(listOf(lower, playA()), commands)
    }

    @Test
    fun `urzadzenie bez sterowania glosnoscia gra bez polecen glosnosci`() = with(Fixture()) {
        spotify.changeDevice(PHONE) { it.copy(supportsVolume = false, volumePercent = null) }
        playing()
        runner.end()
        advance(MINUTE)
        assertEquals(listOf(noShuffle, playA(), pause), commands)
    }

    @Test
    fun `cichsze urzadzenie nie jest podglasniane`() = with(Fixture()) {
        spotify.userSetsVolume(PHONE, 20)
        playing()
        assertEquals(listOf(noShuffle, playA()), commands)
    }

    @Test
    fun `odmowa zmiany glosnosci nie blokuje grania`() = with(Fixture()) {
        spotify.commandError = { if (it is Command.SetVolume) SpotifyException.Http(403, "") else null }
        playing()
        runner.end()
        advance(MINUTE)
        assertEquals(listOf(lower, noShuffle, playA(), pause), commands)
    }

    @Test
    fun `glosnosc zaokraglona przez telefon jest rozpoznana i przywrocona`() = with(Fixture()) {
        spotify.volumeStep = 7
        playing()
        assertEquals(35, spotify.volumeOf(PHONE))
        runner.end()
        advance(MINUTE)
        assertEquals(restore, commands.last())
    }

    @Test
    fun `brak urzadzenia konczy start bez polecenia play`() = with(Fixture()) {
        spotify.removeDevice(PHONE)
        startSide()
        advance(MINUTE)
        assertFailed(SpotifyException.DeviceUnavailable::class.java)
        assertEquals(emptyList<Command>(), commands)
    }

    @Test
    fun `urzadzenie z blokada polecen jest niedostepne`() = with(Fixture()) {
        spotify.changeDevice(PHONE) { it.copy(isRestricted = true) }
        startSide()
        advance(MINUTE)
        assertFailed(SpotifyException.DeviceUnavailable::class.java)
        assertEquals(emptyList<Command>(), commands)
    }

    @Test
    fun `Spotify przyjelo play ale nie zagralo`() = with(Fixture()) {
        spotify.reportLagMs = 10 * MINUTE
        spotify.changeDevice(PHONE) { it.copy(supportsVolume = false) }
        startSide()
        advance(MINUTE)
        assertEquals(SessionState.Ended(side(0), EndReason.NotStarted), state)
        assertEquals(listOf(noShuffle, playA()), commands)
    }

    // Losowanie i powtarzanie

    @Test
    fun `wlaczone losowanie i powtarzanie sa wylaczane zanim strona zagra`() = with(Fixture()) {
        spotify.userShuffles(true)
        spotify.userRepeats(true)
        spotify.autoplay = OTHER_MUSIC
        startSide()
        advance(10_000)
        assertEquals(listOf(lower, noShuffle, noRepeat, playA()), commands)
        advance(3 * MINUTE)
        assertEquals("a2", spotify.playing?.title)
        advance(7 * MINUTE)
        assertEquals(SessionState.SideFinished(side(0)), state)
        assertFalse(spotify.isPlaying)
    }

    @Test
    fun `wylaczane jest tylko to co odczyt pokazal jako wlaczone`() = with(Fixture()) {
        spotify.userRepeats(true)
        playing()
        assertEquals(listOf(lower, noRepeat, playA()), commands)
    }

    @Test
    fun `bez zadnego odczytu wylaczane jest na wszelki wypadek`() = with(Fixture()) {
        val refused = setOf(lower, noShuffle)
        spotify.commandError = { if (it in refused) SpotifyException.Http(403, "") else null }
        playing()
        assertEquals(listOf(lower, noShuffle, noRepeat, playA()), commands)
    }

    @Test
    fun `zmiana utworu w trakcie sesji korzysta z ostatniego odczytu`() = with(Fixture().playing()) {
        assertEquals(listOf(playA(from = 1)), commandsDuring { startSide(trackIndex = 1); advance(10_000) })
        spotify.userShuffles(true)
        advance(10_000)
        assertEquals(listOf(noShuffle, playA()), commandsDuring { startSide(); advance(10_000) })
        assertEquals("a1", spotify.playing?.title)
    }

    @Test
    fun `po nieudanym odczycie nie wiadomo juz czy losowanie jest wylaczone`() = with(Fixture().playing()) {
        spotify.readError = noNetwork()
        advance(6_000)
        spotify.userShuffles(true)
        spotify.readError = null
        val sent = commandsDuring {
            startSide(trackIndex = 1)
            advance(10_000)
        }
        assertEquals(listOf(noShuffle, playA(from = 1)), sent)
    }

    @Test
    fun `losowanie wlaczone tuz przed zmiana utworu nie psuje strony`() = with(Fixture().playing()) {
        spotify.userShuffles(true)
        val sent = commandsDuring {
            startSide(trackIndex = 1)
            advance(10_000)
        }
        assertEquals(listOf(playA(from = 1), noShuffle, playA(from = 1)), sent)
        assertEquals("a2", spotify.playing?.title)
        assertShowsRealProgress()
    }

    @Test
    fun `po obudzeniu z losowaniem strona gra od wybranego miejsca`() = with(Fixture()) {
        spotify.userSwitchesTo(null)
        spotify.userShuffles(true)
        spotify.userRepeats(true)
        startSide(trackIndex = 1, positionMs = 30_000)
        advance(300)
        assertEquals("a3", spotify.playing?.title)
        advance(10_000)
        val play = playA(from = 1, positionMs = 30_000)
        assertEquals(listOf(play, lower, noShuffle, noRepeat, play), commands)
        assertEquals("a2", spotify.playing?.title)
        assertEquals(Mode.PLAYING, active.mode)
        assertShowsRealProgress()
        advance(4 * MINUTE)
        assertEquals("a3", spotify.playing?.title)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `gdy losowanie trafilo na wlasciwy utwor strona nie zaczyna sie od nowa`() = with(Fixture()) {
        spotify.userSwitchesTo(null)
        spotify.shuffle = { listOf(it.first()) + it.drop(1).reversed() }
        spotify.userShuffles(true)
        startSide()
        advance(10_000)
        assertEquals(listOf(playA(), lower, noShuffle), commands)
        advance(3 * MINUTE)
        assertEquals("a2", spotify.playing?.title)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `pauza w trakcie budzenia z losowaniem zatrzymuje wlasciwy utwor`() = with(Fixture()) {
        spotify.userSwitchesTo(null)
        spotify.userShuffles(true)
        startSide()
        advance(500)
        runner.pause()
        advance(10_000)
        assertEquals(listOf(playA(), lower, noShuffle, playA(), pause), commands)
        assertEquals(Mode.PAUSED, active.mode)
        runner.resume()
        advance(10_000)
        assertEquals("a1", spotify.playing?.title)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `nowy wybor po obudzeniu z losowaniem nie czeka na poprzedni`() = with(Fixture()) {
        spotify.userSwitchesTo(null)
        spotify.userShuffles(true)
        startSide()
        advance(250)
        startSide(trackIndex = 1)
        advance(5_000)
        assertEquals(listOf(playA(), noShuffle, playA(from = 1)), commands - lower)
        assertEquals("a2", spotify.playing?.title)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `odmowa wylaczenia losowania nie blokuje startu`() {
        for (error in listOf(SpotifyException.Http(403, ""), SpotifyException.DeviceUnavailable())) with(Fixture()) {
            spotify.commandError = { if (it is Command.DisableShuffle || it is Command.DisableRepeat) error else null }
            spotify.userRepeats(true)
            playing()
            assertEquals(listOf(lower, noRepeat, playA(), noRepeat), commands)
            assertNull(active.problem)
        }
    }

    @Test
    fun `losowanie ktorego nie da sie wylaczyc konczy start po jednym ponowieniu i cisza`() = with(Fixture()) {
        spotify.commandError = { if (it is Command.DisableShuffle) SpotifyException.Http(403, "") else null }
        spotify.userShuffles(true)
        startSide()
        advance(MINUTE)
        assertEquals(listOf(lower, noShuffle, playA(), noShuffle, playA(), pause, restore), commands)
        assertEquals(SessionState.Ended(side(0), EndReason.NotStarted), state)
        assertFalse(spotify.isPlaying)
    }

    @Test
    fun `brak sieci przy wylaczaniu losowania konczy start bledem`() = with(Fixture()) {
        spotify.userShuffles(true)
        spotify.commandError = { if (it is Command.DisableShuffle) noNetwork() else null }
        startSide()
        advance(MINUTE)
        assertFailed(SpotifyException.NoNetwork::class.java)
        assertEquals(listOf(lower, noShuffle, restore), commands)
    }

    // Doganianie płyty, która już gra

    /** Miejsce na stronie, w którym jest teraz igła, jeśli [startOffsetMs] było prawdą w chwili startu testu. */
    private class Gramophone(private val fixture: Fixture, private val startOffsetMs: Long) {
        val sinceMs = fixture.time.nowMs
        fun offsetAt(nowMs: Long) = startOffsetMs + nowMs - sinceMs

        /** O ile Spotify wyprzedza igłę. */
        fun spotifyLeadMs() = with(fixture) {
            val trackIndex = SIDE_A.tracks.indexOfFirst { it.title == spotify.playing?.title }
            SIDE_A.startOf(trackIndex) + spotify.progressMs - offsetAt(time.nowMs)
        }
    }

    private fun Fixture.chase(trackIndex: Int, positionMs: Long): Gramophone {
        val gramophone = Gramophone(this, SIDE_A.startOf(trackIndex) + positionMs)
        startSide(trackIndex = trackIndex, positionMs = positionMs, movingSinceMs = time.nowMs)
        return gramophone
    }

    private val Fixture.plays get() = commands.filterIsInstance<Command.Play>()

    @Test
    fun `Play dostaje miejsce, w ktorym plyta jest w chwili wyslania`() = with(Fixture()) {
        spotify.commandLatencyMs = { 1_600 }
        spotify.userShuffles(true)
        spotify.userRepeats(true)
        val gramophone = chase(trackIndex = 1, positionMs = 30_000)
        advance(20_000)
        assertEquals(listOf(lower, noShuffle, noRepeat), commands.dropLast(1))
        assertTrue("${plays.single()}", plays.single().positionMs > 37_000)
        // Udawane Spotify rusza w połowie czasu odpowiedzi.
        assertEquals(SPOTIFY_START_DELAY_MS - 800, gramophone.spotifyLeadMs())
        assertEquals(Mode.PLAYING, active.mode)
        assertShowsRealProgress()
    }

    @Test
    fun `miejsce sprzed startu tez jest przesuwane`() = with(Fixture()) {
        val recognizedAt = time.nowMs
        advance(40_000)
        startSide(trackIndex = 0, positionMs = 60_000, movingSinceMs = recognizedAt)
        advance(5_000)
        assertEquals(60_000 + time.nowMs - recognizedAt + SPOTIFY_START_DELAY_MS - 50, spotify.progressMs)
    }

    @Test
    fun `w trakcie startu stan pokazuje miejsce plyty`() = with(Fixture()) {
        spotify.commandLatencyMs = { 700 }
        spotify.reportLagMs = 1_000
        val gramophone = chase(trackIndex = 0, positionMs = 10_000)
        var seen = 0
        while (seen == 0 || active.mode == Mode.STARTING) {
            advance(100)
            if (active.mode != Mode.STARTING) break
            assertEquals(gramophone.offsetAt(active.measuredAtMs), active.offsetMs)
            assertTrue("odświeżane przy każdym zdarzeniu", time.nowMs - active.measuredAtMs <= 700)
            seen++
        }
        assertTrue("$seen", seen > 20)
        assertShowsRealProgress()
    }

    @Test
    fun `gdy plyta przejdzie do nastepnego utworu, Spotify zaczyna od niego`() = with(Fixture()) {
        spotify.commandLatencyMs = { 1_000 }
        val gramophone = chase(trackIndex = 0, positionMs = 3 * MINUTE - 500)
        advance(10_000)
        assertEquals(SIDE_A.tracks.drop(1).map { it.uri }, plays.single().trackUris)
        assertEquals("a2", spotify.playing?.title)
        assertEquals(SPOTIFY_START_DELAY_MS - 500, gramophone.spotifyLeadMs())
        assertEquals(1, active.positionAt(time.nowMs).trackIndex)
    }

    @Test
    fun `Play ponowione po losowaniu znowu dogania plyte`() = with(Fixture()) {
        spotify.commandLatencyMs = { 1_000 }
        spotify.userSwitchesTo(null)
        spotify.userShuffles(true)
        val gramophone = chase(trackIndex = 1, positionMs = 30_000)
        advance(20_000)
        // Pierwsze po szukaniu (1 s); między próbami są ściszenie i wyłączenie losowania.
        assertEquals(listOf(playA(from = 1, positionMs = 32_000), playA(from = 1, positionMs = 36_800)), plays)
        assertEquals(SPOTIFY_START_DELAY_MS - 500, gramophone.spotifyLeadMs())
        assertEquals("a2", spotify.playing?.title)
        assertEquals(Mode.PLAYING, active.mode)
        assertShowsRealProgress()
    }

    @Test
    fun `Spotify, ktore ruszylo duzo pozniej, gra dalej i pokazuje swoje miejsce`() = with(Fixture()) {
        chase(trackIndex = 0, positionMs = 30_000)
        while (!spotify.isPlaying) advance(10)
        // Buforowanie: dźwięk rusza 9 s po Play.
        spotify.userSeeksBy(-9_000)
        advance(MINUTE)
        assertEquals(Mode.PLAYING, active.mode)
        assertEquals(1, plays.size)
        assertShowsRealProgress()
    }

    @Test
    fun `strona skonczona w trakcie startu nie rusza w Spotify`() {
        for (leftMs in listOf(0L, 500, 2_000, 5_900)) with(Fixture()) {
            spotify.autoplay = OTHER_MUSIC
            spotify.commandLatencyMs = { 1_000 }
            chase(trackIndex = 2, positionMs = 3 * MINUTE - leftMs)
            advance(MINUTE)
            assertEquals("$leftMs ms", SessionState.SideFinished(side(0)), state)
            assertEquals("$leftMs ms", emptyList<Command.Play>(), plays)
            assertFalse(spotify.isPlaying)
            assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
            assertEquals(emptyList<Char>(), listened)
            assertFalse(runner.isBusy.value)
        }
    }

    @Test
    fun `strona skonczona w trakcie startu zatrzymuje poprzednia plyte`() = with(Fixture()) {
        val previous = ALBUM.copy(id = "inny", tracks = OTHER_MUSIC)
        runner.start(Selection(previous, listOf(Side('A', OTHER_MUSIC)), 0, PHONE), QUIET)
        advance(10_000)
        assertTrue(spotify.isPlaying)
        val sent = commandsDuring {
            startSide(trackIndex = 2, positionMs = 3 * MINUTE, movingSinceMs = time.nowMs)
            advance(MINUTE)
        }
        assertEquals(listOf(pause, restore), sent)
        assertEquals(SessionState.SideFinished(side(0)), state)
        assertFalse(spotify.isPlaying)
        assertFalse(runner.isBusy.value)
    }

    @Test
    fun `pauza w trakcie doganiania zatrzymuje tam, gdzie byla plyta`() = with(Fixture()) {
        val gramophone = chase(trackIndex = 0, positionMs = 30_000)
        advance(150)
        runner.pause()
        advance(10_000)
        assertEquals(Mode.PAUSED, active.mode)
        assertFalse(spotify.isPlaying)
        assertShowsRealProgress()
        assertEquals(gramophone.offsetAt(gramophone.sinceMs) + 2_000.0, spotify.progressMs.toDouble(), 1_500.0)
    }

    @Test
    fun `nowy wybor reczny po doganianiu nie jest juz przesuwany`() = with(Fixture()) {
        chase(trackIndex = 0, positionMs = 30_000)
        advance(10_000)
        startSide(trackIndex = 1, positionMs = 20_000)
        advance(10_000)
        assertEquals(playA(from = 1, positionMs = 20_000), commands.last())
    }

    // Wybór w trakcie sesji

    @Test
    fun `inny utwor na tym samym urzadzeniu rusza od razu i bez ruszania glosnosci`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            startSide(trackIndex = 2)
            advance(10_000)
        }
        assertEquals(listOf(playA(from = 2)), sent)
        assertEquals(2, active.positionAt(time.nowMs).trackIndex)
        runner.end()
        advance(MINUTE)
        assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
    }

    @Test
    fun `ostatni wybor wygrywa gdy start jest w toku`() = with(Fixture()) {
        startSide(trackIndex = 0)
        advance(50)
        startSide(trackIndex = 1)
        advance(50)
        startSide(trackIndex = 2)
        advance(10_000)
        assertEquals(listOf(lower, playA(from = 2)), commands)
        assertEquals(2, active.positionAt(time.nowMs).trackIndex)
    }

    @Test
    fun `zmiana urzadzenia oddaje glosnosc staremu zanim zagra nowe`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            startSide(deviceId = SPEAKER)
            advance(20_000)
        }
        assertEquals(listOf(pause, restore), sent.take(2))
        assertEquals(
            setOf(Command.SetVolume(SPEAKER, QUIET), Command.Play(SPEAKER, SIDE_A.tracks.map { it.uri }, 0)),
            sent.drop(2).toSet(),
        )
        assertEquals(4, sent.size)
        assertEquals(Mode.PLAYING, active.mode)
    }

    // Pauza, wznowienie, koniec

    @Test
    fun `pauza i wznowienie z aplikacji`() = with(Fixture().playing(positionMs = 60_000)) {
        val sent = commandsDuring {
            runner.pause()
            advance(5 * MINUTE)
            assertEquals(Mode.PAUSED, active.mode)
            assertShowsRealProgress()
            runner.resume()
            advance(10_000)
        }
        assertEquals(listOf(pause, resume), sent)
        assertEquals(Mode.PLAYING, active.mode)
        assertShowsRealProgress()
    }

    @Test
    fun `po dlugiej pauzie nieaktywne Spotify nie konczy sesji`() = with(Fixture().playing()) {
        runner.pause()
        advance(MINUTE)
        spotify.userSwitchesTo(null)
        advance(20 * MINUTE)
        assertEquals(Mode.PAUSED, active.mode)
    }

    @Test
    fun `wznowienie w Spotify po pauzie z aplikacji wraca do grania bez polecen`() = with(Fixture().playing()) {
        runner.pause()
        advance(MINUTE)
        val sent = commandsDuring {
            spotify.userResumes()
            advance(MINUTE)
        }
        assertEquals(Mode.PLAYING, active.mode)
        assertEquals(emptyList<Command>(), sent)
    }

    @Test
    fun `szybkie przelaczanie pauzy wysyla tylko to co potrzebne`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            repeat(5) {
                runner.pause()
                runner.resume()
            }
            advance(10_000)
        }
        assertEquals(listOf(pause, resume), sent)
        assertEquals(Mode.PLAYING, active.mode)
        assertTrue(spotify.isPlaying)
    }

    @Test
    fun `koniec sesji zatrzymuje Spotify i dopiero potem przywraca glosnosc`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            runner.end()
            advance(MINUTE)
        }
        assertEquals(listOf(pause, restore), sent)
        assertEquals(SessionState.Ended(side(0), EndReason.ByUser), state)
    }

    @Test
    fun `koniec w trakcie startu nie zostawia grajacej muzyki`() {
        for (delay in 0L..2_000L step 50) with(Fixture()) {
            startSide()
            advance(delay)
            runner.end()
            advance(MINUTE)
            assertFalse("$delay ms", spotify.isPlaying)
            assertEquals("$delay ms", USER_VOLUME, spotify.volumeOf(PHONE))
            assertEquals(SessionState.Ended(side(0), EndReason.ByUser), state)
        }
    }

    @Test
    fun `po zakonczonej sesji nie ma odczytow`() = with(Fixture().playing()) {
        runner.end()
        advance(MINUTE)
        val reads = spotify.reads
        advance(60 * MINUTE)
        assertEquals(reads, spotify.reads)
        assertEquals(0, time.pendingTimers)
    }

    @Test
    fun `odczyty sa rzadkie`() = with(Fixture().playing(index = 0)) {
        var before = spotify.reads
        advance(5 * MINUTE)
        assertTrue(spotify.reads - before in 50..61)
        runner.pause()
        advance(10_000)
        before = spotify.reads
        advance(5 * MINUTE)
        assertTrue(spotify.reads - before in 9..10)
    }

    // Oddanie sterowania

    @Test
    fun `pauza w Spotify oddaje sterowanie i przywraca glosnosc`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            spotify.userPauses()
            advance(10 * MINUTE)
        }
        assertHandedOver(ManualChange.STOPPED)
        assertEquals(listOf(restore), sent)
    }

    @Test
    fun `inna muzyka w srodku strony gra dalej bez naszych polecen`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            spotify.userPlays(OTHER_MUSIC)
            advance(2 * MINUTE)
        }
        assertHandedOver(ManualChange.OTHER_MUSIC)
        assertEquals(listOf(restore), sent)
        assertTrue(spotify.isPlaying)
    }

    @Test
    fun `przewiniecie i nastepny utwor w Spotify oddaja sterowanie`() {
        for (seek in listOf(-60_000L, -15_000L, 15_000L, 120_000L, 3 * MINUTE)) with(Fixture().playing(positionMs = 90_000)) {
            val sent = commandsDuring {
                spotify.userSeeksBy(seek)
                advance(20_000)
            }
            assertHandedOver(ManualChange.SEEKED)
            assertEquals(listOf(restore), sent)
        }
    }

    @Test
    fun `przelaczenie urzadzenia w Spotify oddaje sterowanie i przywraca glosnosc staremu`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            spotify.userSwitchesTo(SPEAKER)
            advance(MINUTE)
        }
        assertHandedOver(ManualChange.OTHER_DEVICE)
        assertEquals(listOf(restore), sent)
        assertTrue(spotify.isPlaying)
    }

    @Test
    fun `glosnosc zmieniona recznie zostaje`() = with(Fixture().playing()) {
        spotify.userSetsVolume(PHONE, 50)
        advance(20_000)
        assertEquals(Mode.PLAYING, active.mode)
        val sent = commandsDuring {
            spotify.userPauses()
            advance(MINUTE)
        }
        assertHandedOver(ManualChange.STOPPED)
        assertEquals(emptyList<Command>(), sent)
    }

    @Test
    fun `zamkniete Spotify oddaje sterowanie`() = with(Fixture().playing()) {
        spotify.userSwitchesTo(null)
        advance(20_000)
        assertHandedOver(ManualChange.STOPPED)
    }

    @Test
    fun `nowy start po oddaniu sterowania dziala od nowa`() = with(Fixture().playing()) {
        spotify.userPauses()
        advance(MINUTE)
        val sent = commandsDuring {
            startSide(index = 1)
            advance(10_000)
        }
        assertEquals(listOf(lower, Command.Play(PHONE, SIDE_B.tracks.map { it.uri }, 0)), sent)
        assertEquals(Mode.PLAYING, active.mode)
    }

    // Koniec strony

    @Test
    fun `cala strona gra do konca i czeka na nastepna`() = with(Fixture().playing()) {
        val sent = commandsDuring { advance(SIDE_A.durationMs) }
        val finished = state as SessionState.SideFinished
        assertEquals(side(1), finished.selection.nextSide)
        assertNull(side(1).nextSide)
        assertEquals(emptyList<Command>(), sent)
        assertEquals(listOf(restore), commandsDuring { advance(MINUTE) })

        startSide(index = 1)
        advance(10_000)
        assertEquals(1, active.selection.sideIndex)
        assertEquals("b1", spotify.playing?.title)
    }

    @Test
    fun `autoodtwarzanie po koncu strony jest szybko zatrzymane`() = with(Fixture()) {
        spotify.autoplay = OTHER_MUSIC
        playing()
        val sent = commandsDuring {
            advance(SIDE_A.durationMs - 10_000)
            advance(5_000)
            assertFalse(spotify.isPlaying)
            advance(MINUTE)
        }
        assertEquals(listOf(pause, restore), sent)
        assertEquals(SessionState.SideFinished(side(0)), state)
    }

    @Test
    fun `spoznione autoodtwarzanie tez jest zatrzymane`() = with(Fixture()) {
        spotify.autoplay = OTHER_MUSIC
        spotify.autoplayDelayMs = 7_000
        playing()
        val sent = commandsDuring { advance(SIDE_A.durationMs + MINUTE) }
        assertEquals(listOf(pause, restore), sent)
        assertEquals(SessionState.SideFinished(side(0)), state)
    }

    @Test
    fun `powtarzanie strony wlaczone w Spotify jest zatrzymane na koncu`() = with(Fixture()) {
        spotify.autoplay = SIDE_A.tracks
        playing()
        val sent = commandsDuring { advance(SIDE_A.durationMs + MINUTE) }
        assertEquals(listOf(pause, restore), sent)
        assertEquals(SessionState.SideFinished(side(0)), state)
    }

    @Test
    fun `muzyka wlaczona recznie po naszej pauzie autoodtwarzania gra dalej`() = with(Fixture()) {
        spotify.autoplay = OTHER_MUSIC
        playing()
        advance(SIDE_A.durationMs)
        spotify.userResumes()
        val sent = commandsDuring { advance(5 * MINUTE) }
        assertEquals(emptyList<Command>(), sent - restore)
        assertTrue(spotify.isPlaying)
    }

    @Test
    fun `nastepna strona w trakcie sprzatania nie gubi poprzedniej glosnosci`() {
        for (delay in 0L..20_000L step 250) with(Fixture()) {
            spotify.autoplay = OTHER_MUSIC
            playing()
            advance(SIDE_A.durationMs - 10_000 + delay)
            startSide(index = 1)
            advance(15_000)
            assertEquals("$delay ms", "b1", spotify.playing?.title)
            assertEquals("$delay ms", QUIET, spotify.volumeOf(PHONE))
            runner.end()
            advance(MINUTE)
            assertEquals("$delay ms", USER_VOLUME, spotify.volumeOf(PHONE))
            assertFalse(spotify.isPlaying)
        }
    }

    @Test
    fun `przenikanie utworow nie wyglada na przewijanie`() = with(Fixture()) {
        spotify.crossfadeMs = 12_000
        spotify.autoplay = OTHER_MUSIC
        playing()
        advance(SIDE_A.durationMs)
        assertEquals(SessionState.SideFinished(side(0)), state)
        assertFalse(spotify.isPlaying)
    }

    @Test
    fun `podmienione nagranie o podobnej dlugosci to ten sam utwor`() = with(Fixture()) {
        spotify.relinked = SIDE_A.tracks.associate {
            it.uri to Track(it.uri + "-relinked", it.title.uppercase(), it.durationMs - 1_900)
        }
        playing()
        advance(SIDE_A.durationMs / 2)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `nagranie o innej dlugosci to inna muzyka`() = with(Fixture()) {
        spotify.relinked = mapOf(SIDE_A.tracks[1].uri to Track("live", "a2", SIDE_A.tracks[1].durationMs + 2_100))
        playing()
        advance(3 * MINUTE + 10_000)
        assertHandedOver(ManualChange.OTHER_MUSIC)
    }

    // Błędy

    @Test
    fun `utrata sieci w srodku strony pokazuje problem i sama mija`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            spotify.readError = noNetwork()
            advance(2 * MINUTE)
            assertEquals(Mode.PLAYING, active.mode)
            assertTrue(active.problem is SpotifyException.NoNetwork)
            assertShowsRealProgress()
            spotify.readError = null
            advance(31_000)
        }
        assertNull(active.problem)
        assertEquals(Mode.PLAYING, active.mode)
        assertEquals(emptyList<Command>(), sent)
    }

    @Test
    fun `siec wraca dlugo po koncu strony i autoodtwarzanie zostaje bo moglo byc wybrane recznie`() = with(Fixture()) {
        spotify.autoplay = OTHER_MUSIC
        playing()
        spotify.readError = noNetwork()
        advance(SIDE_A.durationMs + 5 * MINUTE)
        spotify.readError = null
        val sent = commandsDuring { advance(MINUTE) }
        assertEquals(listOf(restore), sent)
        assertHandedOver(ManualChange.OTHER_MUSIC)
    }

    @Test
    fun `siec wraca krotko po koncu strony i autoodtwarzanie jest zatrzymane`() = with(Fixture()) {
        spotify.autoplay = OTHER_MUSIC
        playing()
        advance(8 * MINUTE)
        spotify.readError = noNetwork()
        advance(3 * MINUTE)
        spotify.readError = null
        val sent = commandsDuring { advance(MINUTE) }
        assertEquals(listOf(pause, restore), sent)
        assertEquals(SessionState.SideFinished(side(0)), state)
    }

    @Test
    fun `pauza bez sieci pokazuje blad a odczyt ustala prawde`() = with(Fixture().playing()) {
        spotify.commandError = { noNetwork() }
        spotify.readError = noNetwork()
        runner.pause()
        advance(MINUTE)
        assertTrue(active.problem is SpotifyException.NoNetwork)
        spotify.commandError = { null }
        spotify.readError = null
        val sent = commandsDuring { advance(MINUTE) }
        assertEquals(Mode.PLAYING, active.mode)
        assertNull(active.problem)
        assertEquals(emptyList<Command>(), sent)
    }

    @Test
    fun `pauza bez sieci po przenikaniu utworow nie wyglada potem na przewijanie`() = with(Fixture()) {
        spotify.crossfadeMs = 12_000
        playing(positionMs = 2 * MINUTE)
        spotify.commandError = { noNetwork() }
        spotify.readError = noNetwork()
        advance(MINUTE + 10_000)
        runner.pause()
        advance(10_000)
        spotify.commandError = { null }
        spotify.readError = null
        advance(MINUTE)
        assertEquals(Mode.PLAYING, active.mode)
        assertShowsRealProgress()
    }

    @Test
    fun `koniec sesji bez sieci zatrzymuje muzyke gdy siec wroci`() = with(Fixture().playing()) {
        spotify.commandError = { noNetwork() }
        spotify.readError = noNetwork()
        runner.end()
        advance(MINUTE)
        assertFailed(SpotifyException.NoNetwork::class.java)
        spotify.commandError = { null }
        spotify.readError = null
        val sent = commandsDuring { advance(MINUTE) }
        assertEquals(listOf(pause, restore), sent)
        assertFalse(spotify.isPlaying)
    }

    @Test
    fun `start bez sieci konczy sie bledem i nie rusza sam pozniej`() = with(Fixture()) {
        spotify.commandError = { noNetwork() }
        spotify.readError = noNetwork()
        startSide()
        advance(MINUTE)
        assertFailed(SpotifyException.NoNetwork::class.java)
        spotify.commandError = { null }
        spotify.readError = null
        advance(10 * MINUTE)
        assertEquals(emptyList<Command>(), commands)
    }

    @Test
    fun `play przerwany utrata sieci nie jest ponawiany a glosnosc wraca`() = with(Fixture()) {
        spotify.commandError = { if (it is Command.Play) noNetwork() else null }
        startSide()
        advance(MINUTE)
        assertEquals(SessionState.Ended(side(0), EndReason.NotStarted), state)
        assertEquals(listOf(lower, playA(), restore), commands)
    }

    @Test
    fun `nieudana zmiana utworu nie zostawia grajacej plyty bez sesji`() = with(Fixture().playing()) {
        spotify.commandError = { if (it is Command.Play) SpotifyException.Http(502, "") else null }
        val sent = commandsDuring {
            startSide(trackIndex = 2)
            advance(MINUTE)
        }
        assertFailed(SpotifyException.Http::class.java)
        assertEquals(listOf(playA(from = 2), pause, restore), sent)
    }

    @Test
    fun `wygasle logowanie konczy sesje i przerywa zapytania`() = with(Fixture().playing()) {
        spotify.readError = SpotifyException.LoginRequired()
        advance(10_000)
        assertFailed(SpotifyException.LoginRequired::class.java)
        val reads = spotify.reads
        val sent = commandsDuring { advance(10 * MINUTE) }
        assertEquals(emptyList<Command>(), sent)
        assertEquals(reads, spotify.reads)
    }

    @Test
    fun `brak Premium konczy start po pierwszej odmowie`() = with(Fixture()) {
        spotify.commandError = { if (it is Command.FindDevice) null else SpotifyException.PremiumRequired() }
        startSide()
        advance(MINUTE)
        assertFailed(SpotifyException.PremiumRequired::class.java)
        assertEquals(listOf(lower), commands)
    }

    @Test
    fun `chwilowy limit wstrzymuje odczyty na podany czas`() = with(Fixture().playing()) {
        spotify.readError = SpotifyException.RateLimited(90)
        advance(5_100)
        val reads = spotify.reads
        spotify.readError = null
        advance(80_000)
        assertTrue(active.problem is SpotifyException.RateLimited)
        assertEquals(reads, spotify.reads)
        advance(15_000)
        assertNull(active.problem)
        assertEquals(Mode.PLAYING, active.mode)
    }

    @Test
    fun `wyczerpany limit konta konczy sesje bez dalszych zapytan`() = with(Fixture().playing()) {
        spotify.readError = SpotifyException.QuotaExceeded(3_600)
        advance(10_000)
        assertFailed(SpotifyException.QuotaExceeded::class.java)
        val reads = spotify.reads
        val sent = commandsDuring { advance(120 * MINUTE) }
        assertEquals(emptyList<Command>(), sent)
        assertEquals(reads, spotify.reads)
    }

    @Test
    fun `odmowa pauzy wraca do grania z bledem i bez ponawiania`() = with(Fixture().playing()) {
        spotify.commandError = { SpotifyException.Http(500, "") }
        val sent = commandsDuring {
            runner.pause()
            advance(200)
            assertEquals(Mode.PLAYING, active.mode)
            assertTrue(active.problem is SpotifyException.Http)
            advance(MINUTE)
        }
        assertEquals(listOf(pause), sent)
        assertNull(active.problem)
    }

    @Test
    fun `wznowienie na zniknietym urzadzeniu konczy sesje, zeby dalo sie puscic strone od nowa`() =
        with(Fixture().playing()) {
            runner.pause()
            advance(MINUTE)
            spotify.commandError = { SpotifyException.DeviceUnavailable() }
            val sent = commandsDuring {
                runner.resume()
                advance(1_000)
            }
            assertEquals(resume, sent.first())
            val reason = (runner.state.value as SessionState.Ended).reason as EndReason.Failed
            assertTrue(reason.error is SpotifyException.DeviceUnavailable)
        }

    @Test
    fun `pauza po wznowieniu, ktore nie doszlo bez sieci, nie jest reczna zmiana`() = with(Fixture().playing()) {
        runner.pause()
        advance(MINUTE)
        spotify.commandError = { SpotifyException.NoNetwork(Exception()) }
        spotify.readError = SpotifyException.NoNetwork(Exception())
        runner.resume()
        advance(30_000)
        runner.pause()
        advance(5_000)
        spotify.commandError = { null }
        spotify.readError = null
        advance(2 * MINUTE)
        assertEquals(Mode.PAUSED, active.mode)
    }

    @Test
    fun `zmiana glosnosci w trakcie sesji dziala od razu, a po sesji wraca ta sprzed niej`() =
        with(Fixture().playing()) {
            for (percent in listOf(60, 10)) {
                runner.setVolume(percent)
                advance(10_000)
                assertEquals(percent, spotify.volumeOf(PHONE))
                assertEquals(SavedVolume(PHONE, USER_VOLUME, percent), memory.load())
            }
            assertTrue(spotify.isPlaying)
            runner.end()
            advance(MINUTE)
            assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
        }

    @Test
    fun `start tej samej strony z inna glosnoscia ustawia nowa`() = with(Fixture().playing()) {
        runner.start(side(0, PHONE), volumePercent = 50)
        advance(10_000)
        assertEquals(50, spotify.volumeOf(PHONE))
        runner.end()
        advance(MINUTE)
        assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
    }

    // Głośność po zabiciu procesu

    private val lowered = SavedVolume(PHONE, USER_VOLUME, QUIET)

    /** Proces zginął w trakcie sesji, a Spotify zostało ciche i w pauzie. */
    private fun left(volume: Int = QUIET) = Fixture(lowered).apply { spotify.userSetsVolume(PHONE, volume) }

    @Test
    fun `glosnosc jest zapisana zanim wyjdzie sciszenie i znika po przywroceniu`() = with(Fixture()) {
        val savedAtCommand = mutableListOf<Pair<Command, SavedVolume?>>()
        spotify.commandError = { savedAtCommand += it to memory.saved; null }
        playing()
        assertEquals(lowered, memory.saved)
        runner.end()
        advance(MINUTE)
        val volumes = savedAtCommand.filter { (command, _) -> command is Command.SetVolume }
        assertEquals(listOf(lower to lowered, restore to lowered), volumes)
        assertNull(memory.saved)
    }

    @Test
    fun `po zabitym procesie glosnosc wraca przy nastepnym uruchomieniu`() = with(Fixture().playing()) {
        val sent = commandsDuring {
            restartProcess { spotify.userPauses() }
            advance(MINUTE)
        }
        assertEquals(listOf(restore), sent)
        assertEquals(SessionState.Idle, state)
        assertNull(memory.saved)
        assertEquals(listOf(false, true, false), busyChanges.takeLast(3))
        assertEquals(0, time.pendingTimers)
    }

    @Test
    fun `glosnosc zaokraglona przez telefon wraca po zabitym procesie`() = with(Fixture()) {
        spotify.volumeStep = 7
        playing()
        restartProcess { spotify.userPauses() }
        advance(MINUTE)
        assertEquals(restore, commands.last())
        assertNull(memory.saved)
    }

    @Test
    fun `grajaca muzyka nie jest podglasniana a wpis czeka`() = with(Fixture().playing()) {
        restartProcess()
        val reads = spotify.reads
        val sent = commandsDuring { advance(5 * MINUTE) }
        assertEquals(emptyList<Command>(), sent)
        assertEquals(reads + 1, spotify.reads)
        assertEquals(lowered, memory.saved)
        assertFalse(runner.isBusy.value)
        restartProcess { spotify.userPauses() }
        advance(MINUTE)
        assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
        assertNull(memory.saved)
    }

    @Test
    fun `glosnosc zmieniona przez uzytkownika kasuje wpis bez polecen`() = with(left(volume = 50)) {
        advance(MINUTE)
        assertEquals(emptyList<Command>(), commands)
        assertNull(memory.saved)
        assertFalse(runner.isBusy.value)
    }

    @Test
    fun `wpis innego urzadzenia i nieaktywne Spotify czekaja na nastepny raz`() {
        for (device in listOf(SPEAKER, null)) with(left()) {
            spotify.userSwitchesTo(device)
            advance(MINUTE)
            assertEquals(emptyList<Command>(), commands)
            assertEquals(1, spotify.reads)
            assertEquals(lowered, memory.saved)
            assertFalse(runner.isBusy.value)
        }
    }

    @Test
    fun `blad odczytu po uruchomieniu jest cichy i nie jest ponawiany`() {
        val errors = listOf(SpotifyException.LoginRequired(), noNetwork(), SpotifyException.RateLimited(3_600))
        for (error in errors) with(left()) {
            spotify.readError = error
            advance(10 * MINUTE)
            assertEquals(SessionState.Idle, state)
            assertEquals(1, spotify.reads)
            assertEquals(lowered, memory.saved)
            assertFalse(runner.isBusy.value)
            assertEquals(0, time.pendingTimers)
        }
    }

    @Test
    fun `bez wpisu uruchomienie o nic nie pyta`() = with(Fixture()) {
        advance(MINUTE)
        assertEquals(0, spotify.reads)
        assertEquals(listOf(false), busyChanges)
    }

    @Test
    fun `start w dowolnej chwili odzyskiwania oddaje na koniec glosnosc z wpisu`() {
        for (delay in 0L..2_000L step 50) with(left()) {
            advance(delay)
            startSide()
            advance(10_000)
            assertEquals("$delay ms", QUIET, spotify.volumeOf(PHONE))
            assertEquals("$delay ms", Mode.PLAYING, active.mode)
            assertEquals("$delay ms", lowered, memory.saved)
            runner.end()
            advance(MINUTE)
            assertEquals("$delay ms", USER_VOLUME, spotify.volumeOf(PHONE))
            assertNull("$delay ms", memory.saved)
        }
    }

    @Test
    fun `start przerwany w trakcie odzyskiwania nie gubi glosnosci`() {
        for (delay in 0L..2_000L step 50) with(left()) {
            startSide()
            advance(delay)
            runner.end()
            advance(MINUTE)
            assertEquals("$delay ms", USER_VOLUME, spotify.volumeOf(PHONE))
            assertNull("$delay ms", memory.saved)
        }
    }

    @Test
    fun `start przy grajacej muzyce z zabitej sesji oddaje na koniec glosnosc z wpisu`() = with(Fixture().playing()) {
        restartProcess()
        advance(MINUTE)
        val sent = commandsDuring {
            startSide(index = 1)
            advance(10_000)
            runner.end()
            advance(MINUTE)
        }
        assertEquals(listOf(noShuffle, Command.Play(PHONE, SIDE_B.tracks.map { it.uri }, 0), pause, restore), sent)
        assertNull(memory.saved)
    }

    @Test
    fun `glosnosc zmieniona przed nowym startem jest nowa glosnoscia do przywrocenia`() = with(Fixture().playing()) {
        restartProcess()
        advance(MINUTE)
        spotify.userSetsVolume(PHONE, 60)
        startSide()
        advance(10_000)
        assertEquals(SavedVolume(PHONE, 60, QUIET), memory.saved)
        runner.end()
        advance(MINUTE)
        assertEquals(60, spotify.volumeOf(PHONE))
        assertNull(memory.saved)
    }

    @Test
    fun `po bledzie koncowym wpis zostaje na nastepny raz`() {
        val errors = listOf(
            SpotifyException.LoginRequired(), SpotifyException.PremiumRequired(), SpotifyException.QuotaExceeded(60),
        )
        for (error in errors) with(Fixture().playing()) {
            spotify.readError = error
            advance(10_000)
            assertFailed(error.javaClass)
            assertEquals(lowered, memory.saved)
            assertFalse(runner.isBusy.value)
            spotify.readError = null
            startSide()
            advance(10_000)
            runner.end()
            advance(MINUTE)
            assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
            assertNull(memory.saved)
        }
    }

    @Test
    fun `nieudane przywrocenie zostawia wpis i nie jest ponawiane w petli`() {
        val errors = listOf(SpotifyException.Http(403, ""), SpotifyException.DeviceUnavailable(), noNetwork())
        for (error in errors) with(Fixture().playing()) {
            spotify.commandError = { if (it == restore) error else null }
            runner.end()
            advance(10 * MINUTE)
            assertEquals(1, commands.count { it == restore })
            assertEquals(lowered, memory.saved)
            assertFalse(runner.isBusy.value)
            spotify.commandError = { null }
            restartProcess()
            advance(MINUTE)
            assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
            assertNull(memory.saved)
        }
    }

    @Test
    fun `przywrocenie na nieaktywnym urzadzeniu zostawia wpis dopoki go nie widac`() = with(Fixture().playing()) {
        spotify.userSwitchesTo(SPEAKER)
        advance(MINUTE)
        assertEquals(restore, commands.last())
        assertEquals(lowered, memory.saved)
        spotify.userPauses()
        spotify.userSwitchesTo(PHONE)
        val sent = commandsDuring {
            restartProcess()
            advance(MINUTE)
        }
        assertEquals(emptyList<Command>(), sent)
        assertNull(memory.saved)
    }

    @Test
    fun `po zmianie urzadzenia wpis dotyczy nowego a stare ma juz swoja glosnosc`() = with(Fixture().playing()) {
        startSide(deviceId = SPEAKER)
        advance(20_000)
        assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
        assertEquals(SavedVolume(SPEAKER, USER_VOLUME, QUIET), memory.saved)
        runner.end()
        advance(MINUTE)
        assertEquals(USER_VOLUME, spotify.volumeOf(SPEAKER))
        assertNull(memory.saved)
    }

    // Co widzi usługa na pierwszym planie

    @Test
    fun `isBusy zapala sie nie pozniej niz sesja i gasnie raz po sprzataniu`() = with(Fixture()) {
        val sessionsWithoutBusy = mutableListOf<SessionState>()
        scope.launch(Dispatchers.Unconfined) {
            runner.state.collect { if (it is SessionState.Active && !runner.isBusy.value) sessionsWithoutBusy += it }
        }
        spotify.autoplay = OTHER_MUSIC
        playing()
        advance(SIDE_A.durationMs - 10_000)
        assertTrue(runner.isBusy.value)
        advance(MINUTE)
        assertEquals(SessionState.SideFinished(side(0)), state)
        assertEquals(restore, commands.last())
        assertEquals(listOf(false, true, false), busyChanges)
        assertEquals(emptyList<SessionState>(), sessionsWithoutBusy)
    }

    @Test
    fun `isBusy gasnie po kazdym rodzaju konca`() {
        val endings = listOf<Fixture.() -> Unit>(
            { runner.end() },
            { spotify.userPauses() },
            { spotify.userPlays(OTHER_MUSIC) },
            { spotify.userSwitchesTo(null) },
            { spotify.readError = SpotifyException.LoginRequired() },
            { spotify.commandError = { SpotifyException.Http(500, "") }; runner.end() },
            { spotify.removeDevice(SPEAKER); startSide(deviceId = SPEAKER) },
        )
        for ((index, end) in endings.withIndex()) with(Fixture().playing()) {
            end()
            advance(MINUTE)
            assertEquals("koniec $index", listOf(false, true, false), busyChanges)
            assertEquals("koniec $index", 0, time.pendingTimers)
        }
    }

    @Test
    fun `bez sieci po koncu sesji isBusy gasnie po kilku minutach a wpis zostaje`() = with(Fixture().playing()) {
        spotify.commandError = { noNetwork() }
        spotify.readError = noNetwork()
        runner.end()
        advance(TIDY_UP_MS - MINUTE)
        assertTrue(runner.isBusy.value)
        advance(2 * MINUTE)
        assertEquals(listOf(false, true, false), busyChanges)
        assertEquals(lowered, memory.saved)
        val reads = spotify.reads
        advance(60 * MINUTE)
        assertEquals(reads, spotify.reads)
        assertEquals(0, time.pendingTimers)

        spotify.commandError = { null }
        spotify.readError = null
        restartProcess { spotify.userPauses() }
        advance(MINUTE)
        assertEquals(USER_VOLUME, spotify.volumeOf(PHONE))
    }

    @Test
    fun `dlugi limit zapytan po koncu sesji nie trzyma uslugi`() = with(Fixture().playing()) {
        spotify.commandError = { SpotifyException.RateLimited(3_600) }
        runner.end()
        advance(1_000)
        assertFalse(runner.isBusy.value)
        assertEquals(lowered, memory.saved)
    }

    @Test
    fun `sesja bez sieci konczy sie bledem kilka minut po wyliczonym koncu strony`() = with(Fixture().playing()) {
        spotify.readError = noNetwork()
        advance(SIDE_A.durationMs + TIDY_UP_MS)
        assertTrue(state is SessionState.Active)
        advance(2 * MINUTE)
        assertFailed(SpotifyException.NoNetwork::class.java)
        assertEquals(listOf(false, true, false), busyChanges)
        assertEquals(lowered, memory.saved)
        assertEquals(0, time.pendingTimers)
    }

    @Test
    fun `pauza bez sieci nie konczy sesji`() = with(Fixture().playing()) {
        runner.pause()
        advance(MINUTE)
        spotify.readError = noNetwork()
        advance(60 * MINUTE)
        assertEquals(Mode.PAUSED, active.mode)
        assertTrue(runner.isBusy.value)
    }

    // Historia

    @Test
    fun `odsluch liczy sie raz po polowie strony`() = with(Fixture().playing()) {
        advance(SIDE_A.durationMs / 2 - 20_000)
        assertEquals(emptyList<Char>(), listened)
        advance(30_000)
        assertEquals(listOf('A'), listened)
        startSide(trackIndex = 2)
        advance(SIDE_A.durationMs + MINUTE)
        assertEquals(listOf('A'), listened)
        startSide(index = 1)
        advance(SIDE_B.durationMs + MINUTE)
        assertEquals(listOf('A', 'B'), listened)
    }

    @Test
    fun `strona puszczona drugi raz od poczatku to drugi odsluch, a poprawka w pierwszej minucie nie`() =
        with(Fixture().playing()) {
            advance(40_000)
            startSide(trackIndex = 0)
            advance(SIDE_A.durationMs / 2 - 30_000)
            assertEquals(listOf('A'), listened)
            startSide(trackIndex = 0)
            advance(SIDE_A.durationMs / 2 - 10_000)
            assertEquals(listOf('A'), listened)
            advance(20_000)
            assertEquals(listOf('A', 'A'), listened)
        }

    @Test
    fun `krotki fragment i przewiniecie nie licza sie jako odsluch`() = with(Fixture().playing(trackIndex = 2)) {
        advance(5 * MINUTE)
        assertEquals(SessionState.SideFinished(side(0)), state)
        assertEquals(emptyList<Char>(), listened)
    }

    @Test
    fun `poprawienie utworu w trakcie nie zeruje odsluchu`() = with(Fixture().playing()) {
        advance(2 * MINUTE)
        startSide(trackIndex = 1)
        advance(3 * MINUTE + 20_000)
        assertEquals(listOf('A'), listened)
    }

    // Korutyny

    @Test
    fun `anulowanie przerywa wszystko bez dalszych zapytan`() {
        for (delay in listOf(0L, 50L, 700L, 10_000L, 12_340L)) with(Fixture()) {
            startSide()
            advance(delay)
            close()
            val sent = commands.size
            val reads = spotify.reads
            advance(MINUTE)
            assertTrue(scope.coroutineContext.job.isCompleted)
            assertEquals(0, time.pendingTimers)
            assertEquals(sent, commands.size)
            assertEquals(reads, spotify.reads)
        }
    }
}
