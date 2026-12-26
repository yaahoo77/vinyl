package pl.winyl.core.session

import kotlinx.coroutines.job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track

/** Całe scenariusze na udawanym Spotify i zegarze. */
class SessionRunnerTest {
    private val lower = Command.SetVolume(PHONE, QUIET)
    private val restore = Command.SetVolume(PHONE, USER_VOLUME)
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
        assertEquals(listOf(playA(), pause), commands)
    }

    @Test
    fun `cichsze urzadzenie nie jest podglasniane`() = with(Fixture()) {
        spotify.userSetsVolume(PHONE, 20)
        playing()
        assertEquals(listOf(playA()), commands)
    }

    @Test
    fun `odmowa zmiany glosnosci nie blokuje grania`() = with(Fixture()) {
        spotify.commandError = { if (it is Command.SetVolume) SpotifyException.Http(403, "") else null }
        playing()
        runner.end()
        advance(MINUTE)
        assertEquals(listOf(lower, playA(), pause), commands)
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
        assertEquals(listOf(playA()), commands)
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
    fun `wznowienie na zniknietym urzadzeniu zostaje w pauzie`() = with(Fixture().playing()) {
        runner.pause()
        advance(MINUTE)
        spotify.commandError = { SpotifyException.DeviceUnavailable() }
        val sent = commandsDuring {
            runner.resume()
            advance(1_000)
        }
        assertEquals(listOf(resume), sent)
        assertEquals(Mode.PAUSED, active.mode)
        assertTrue(active.problem is SpotifyException.DeviceUnavailable)
    }

    // Historia

    @Test
    fun `odsluch liczy sie raz po polowie strony`() = with(Fixture().playing()) {
        advance(SIDE_A.durationMs / 2 - 20_000)
        assertEquals(emptyList<Char>(), listened)
        advance(30_000)
        assertEquals(listOf('A'), listened)
        startSide(trackIndex = 0)
        advance(SIDE_A.durationMs + MINUTE)
        assertEquals(listOf('A'), listened)
        startSide(index = 1)
        advance(SIDE_B.durationMs + MINUTE)
        assertEquals(listOf('A', 'B'), listened)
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
