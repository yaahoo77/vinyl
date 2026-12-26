package pl.winyl.core.session

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyException

class SessionPropertyTest {
    /** Dowolne zdarzenia w dowolnej kolejności, także takie, których prawdziwe Spotify by nie dało. */
    @Test
    fun `maszyna trzyma zasady przy losowych zdarzeniach`() {
        val seen = mutableSetOf<String>()
        repeat(3_000) { seed ->
            val random = Random(seed)
            var session = Session()
            var nowMs = 0L
            var starts = 0
            var plays = 0
            var resumePresses = 0
            var resumes = 0
            var lowerings = 0
            var restores = 0
            var inFlight: Command? = null
            var handedOver = false

            repeat(80) {
                nowMs += random.nextLong(1, 8_000)
                val event = randomEvent(random, session, inFlight, nowMs)
                when (event) {
                    is SessionEvent.Start -> { starts++; handedOver = false }
                    SessionEvent.Resume -> resumePresses++
                    SessionEvent.CommandDone, is SessionEvent.CommandFailed, is SessionEvent.DeviceFound -> inFlight = null
                    else -> Unit
                }
                val step = session.on(event, nowMs)
                session = step.session
                val commands = step.effects.filterIsInstance<Command>()
                val state = session.state
                if (state is SessionState.Ended && state.reason is EndReason.HandedOver) handedOver = true
                seen += state.javaClass.simpleName + ((state as? SessionState.Ended)?.reason?.javaClass?.simpleName ?: "")

                assertTrue("najwyżej jedno polecenie w drodze, ziarno $seed", commands.size + (if (inFlight != null) 1 else 0) <= 1)
                for (command in commands) {
                    inFlight = command
                    when (command) {
                        is Command.Play -> plays++
                        is Command.Resume -> resumes++
                        is Command.SetVolume -> if (command.previous != null) lowerings++ else restores++
                        is Command.Pause, is Command.FindDevice -> Unit
                    }
                    if (handedOver) assertTrue("po oddaniu sterowania $command, ziarno $seed", command is Command.SetVolume)
                }
                assertTrue("play bez decyzji użytkownika, ziarno $seed", plays <= starts)
                assertTrue("resume bez decyzji użytkownika, ziarno $seed", resumes <= resumePresses)
                assertTrue("drugie przywrócenie głośności, ziarno $seed", restores <= lowerings)
                if (state is SessionState.Active && inFlight == null) {
                    assertNotNull("sesja bez odczytów, ziarno $seed", session.nextReadAtMs)
                }
            }
        }
        assertEquals(
            setOf("Active", "SideFinished", "EndedByUser", "EndedHandedOver", "EndedNotStarted", "EndedFailed"),
            seen,
        )
    }

    private fun randomEvent(random: Random, session: Session, inFlight: Command?, nowMs: Long): SessionEvent {
        val roll = random.nextInt(100)
        return when {
            roll < 4 || session.state == SessionState.Idle ->
                SessionEvent.Start(
                    side(random.nextInt(2), if (random.nextInt(5) == 0) SPEAKER else PHONE),
                    trackIndex = random.nextInt(2),
                    positionMs = random.nextLong(2 * MINUTE),
                    volumePercent = QUIET,
                )
            roll < 8 -> SessionEvent.Pause
            roll < 12 -> SessionEvent.Resume
            roll < 14 -> SessionEvent.End
            roll < 50 && inFlight != null -> when {
                random.nextInt(8) == 0 -> SessionEvent.CommandFailed(randomError(random))
                inFlight is Command.FindDevice -> SessionEvent.DeviceFound(randomDevice(random, inFlight.deviceId))
                else -> SessionEvent.CommandDone
            }
            roll < 54 -> SessionEvent.ReadFailed(randomError(random), nowMs)
            else -> SessionEvent.StateRead(randomPlayback(random, session.state, nowMs), nowMs - random.nextLong(0, 3_000))
        }
    }

    private fun randomDevice(random: Random, id: String) = Device(
        id, id, "",
        isActive = random.nextBoolean(),
        isRestricted = random.nextInt(20) == 0,
        volumePercent = listOf(null, 20, QUIET, 50, USER_VOLUME).random(random),
        supportsVolume = random.nextInt(5) != 0,
    )

    /** Zwykle zgodne z sesją, żeby losowe ciągi dochodziły też do końca strony. */
    private fun randomPlayback(random: Random, state: SessionState, nowMs: Long): PlaybackState? {
        val selection = state.selection
        val device = randomDevice(random, selection?.deviceId ?: PHONE).copy(volumePercent = listOf(QUIET, QUIET, QUIET, 60).random(random))
        return when (random.nextInt(12)) {
            0 -> null
            1 -> PlaybackState(device, random.nextBoolean(), null, 0)
            2 -> PlaybackState(device, random.nextBoolean(), OTHER_MUSIC.random(random), random.nextLong(60_000))
            3 -> PlaybackState(randomDevice(random, SPEAKER), true, SIDE_A.tracks[0], 0)
            4 -> PlaybackState(device, true, ALBUM.tracks.random(random), random.nextLong(120_000))
            else -> {
                val active = state as? SessionState.Active ?: return null
                val offsetMs = active.offsetMs + if (active.mode == Mode.PLAYING) nowMs - active.measuredAtMs else 0
                if (offsetMs >= active.selection.side.durationMs) {
                    return PlaybackState(device, random.nextBoolean(), OTHER_MUSIC[0], offsetMs - active.selection.side.durationMs)
                }
                val position = active.selection.side.positionAt(offsetMs)
                val track = active.selection.side.tracks[position.trackIndex]
                val isPlaying = active.mode != Mode.PAUSED || random.nextInt(10) == 0
                PlaybackState(device, isPlaying, track, position.positionMs)
            }
        }
    }

    private fun randomError(random: Random) = when (random.nextInt(12)) {
        0 -> SpotifyException.LoginRequired()
        1 -> SpotifyException.PremiumRequired()
        2 -> SpotifyException.QuotaExceeded(60)
        3, 4 -> SpotifyException.DeviceUnavailable()
        5, 6 -> SpotifyException.RateLimited(5)
        7, 8 -> SpotifyException.Http(500, "")
        else -> noNetwork()
    }

    private fun randomConditions(random: Random) = Fixture().apply {
        val slowest = random.nextLong(100, 2_500)
        spotify.commandLatencyMs = { random.nextLong(50, slowest) }
        spotify.readLatencyMs = { random.nextLong(50, slowest) }
        spotify.reportLagMs = random.nextLong(0, 4_000)
        spotify.crossfadeMs = listOf(0L, 0L, 5_000L, 12_000L).random(random)
        spotify.volumeStep = listOf(1, 7).random(random)
        if (random.nextBoolean()) spotify.autoplay = OTHER_MUSIC
        spotify.autoplayDelayMs = random.nextLong(0, 5_000)
        if (random.nextBoolean()) spotify.userSwitchesTo(null)
    }

    private fun Fixture.pressSomething(random: Random) {
        when (random.nextInt(6)) {
            0, 1 -> startSide(random.nextInt(2), random.nextInt(2), random.nextLong(60_000))
            2, 3 -> runner.pause()
            4 -> runner.resume()
            else -> runner.end()
        }
    }

    @Test
    fun `samo klikanie w aplikacji nigdy nie wyglada na reczna zmiane w Spotify`() {
        repeat(3_000) { seed ->
            val random = Random(seed)
            with(randomConditions(random)) {
                startSide()
                repeat(15) {
                    advance(if (random.nextBoolean()) random.nextLong(3_000) else random.nextLong(3 * MINUTE))
                    val reason = (state as? SessionState.Ended)?.reason
                    assertTrue("$reason, ziarno $seed", reason == null || reason == EndReason.ByUser)
                    pressSomething(random)
                }
                advance(40_000)
                // Tuż po końcu strony sesja może jeszcze nie wiedzieć, co zrobiło Spotify.
                val isSideEnding = (state as? SessionState.Active)?.let { it.endsAtMs < time.nowMs + 1_000 } ?: true
                if (isSideEnding) advance(40_000)
                val shouldPlay = (state as? SessionState.Active)?.mode == Mode.PLAYING
                assertEquals("$state, ziarno $seed", shouldPlay, spotify.isPlaying)

                runner.end()
                advance(MINUTE)
                assertFalse("gra po końcu, ziarno $seed", spotify.isPlaying)
                assertEquals("głośność, ziarno $seed", USER_VOLUME, spotify.volumeOf(PHONE))
                assertEquals(0, time.pendingTimers)
            }
        }
    }

    @Test
    fun `reczna zmiana w srodku strony zawsze oddaje sterowanie bez polecen odtwarzania`() {
        repeat(3_000) { seed ->
            val random = Random(seed)
            with(randomConditions(random)) {
                startSide()
                advance(MINUTE + random.nextLong(3 * MINUTE))
                val changesVolume = random.nextBoolean()
                if (changesVolume) {
                    spotify.userSetsVolume(PHONE, 56)
                    advance(12_000)
                }
                val sent = commandsDuring {
                    when (random.nextInt(5)) {
                        0 -> spotify.userPauses()
                        1 -> spotify.userPlays(OTHER_MUSIC, random.nextLong(60_000))
                        2 -> spotify.userSeeksBy(-30_000)
                        3 -> spotify.userSeeksBy(30_000)
                        else -> spotify.userSwitchesTo(SPEAKER)
                    }
                    advance(25_000)
                    assertTrue("$state, ziarno $seed", (state as SessionState.Ended).reason is EndReason.HandedOver)
                    advance(20 * MINUTE)
                }
                assertTrue("$sent, ziarno $seed", sent.all { it is Command.SetVolume } && sent.size <= 1)
                assertEquals("głośność, ziarno $seed", if (changesVolume) 56 else USER_VOLUME, spotify.volumeOf(PHONE))
            }
        }
    }

    @Test
    fun `po przerwach w sieci plyta nie gra bez sesji a glosnosc jest przywracana`() {
        repeat(3_000) { seed ->
            val random = Random(seed)
            with(randomConditions(random)) {
                startSide()
                repeat(12) {
                    advance(random.nextLong(MINUTE))
                    val isOffline = random.nextInt(3) == 0
                    spotify.readError = if (isOffline) noNetwork() else null
                    spotify.commandError = { if (isOffline) noNetwork() else null }
                    if (random.nextBoolean()) pressSomething(random)
                }
                spotify.readError = null
                spotify.commandError = { null }
                runner.end()
                advance(2 * MINUTE)
                // Autoodtwarzania, które ruszyło bez sieci już po sesji, nie da się odróżnić od wyboru użytkownika.
                // Pauza kończąca sesję nie jest ponawiana w pętli, więc płyta może grać dalej tylko wtedy,
                // gdy pauza została wysłana i trafiła na brak sieci.
                val sincePlay = commands.takeLastWhile { it !is Command.Play && it !is Command.Resume }
                assertTrue("$state, ziarno $seed", spotify.playing !in ALBUM.tracks || Command.Pause(PHONE) in sincePlay)
                // Przywrócenie, które trafiło na brak sieci, nie jest ponawiane.
                val lastVolume = commands.filterIsInstance<Command.SetVolume>().lastOrNull()?.percent
                assertTrue("głośność, ziarno $seed", USER_VOLUME in listOf(spotify.volumeOf(PHONE), lastVolume))
                assertEquals(0, time.pendingTimers)
            }
        }
    }
}
