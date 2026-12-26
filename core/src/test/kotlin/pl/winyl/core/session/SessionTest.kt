package pl.winyl.core.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.Track

/** Wyścigi i kolejność zdarzeń, których nie da się wywołać samym czasem. */
class SessionTest {
    private var session = Session()
    private var nowMs = 0L

    private fun on(event: SessionEvent, afterMs: Long = 0): List<SessionEffect> {
        nowMs += afterMs
        val step = session.on(event, nowMs)
        session = step.session
        return step.effects
    }

    private fun device(volume: Int = QUIET, id: String = PHONE) =
        Device(id, id, "", isActive = true, isRestricted = false, volumePercent = volume, supportsVolume = true)

    private fun playback(track: Track = SIDE_A.tracks[0], progressMs: Long, isPlaying: Boolean = true, volume: Int = QUIET) =
        PlaybackState(device(volume), isPlaying, track, progressMs)

    private fun read(playback: PlaybackState?, sentAtMs: Long = nowMs) =
        on(SessionEvent.StateRead(playback, sentAtMs))

    /** Urządzenie znalezione, a losowanie i powtarzanie na pewno wyłączone: następne polecenie to play. */
    private fun found() {
        assertEquals(listOf(Command.DisableShuffle(PHONE)), on(SessionEvent.DeviceFound(device(QUIET))))
        on(SessionEvent.CommandDone)
        assertTrue(read(playback(progressMs = 0, isPlaying = false)).single() is Command.Play)
    }

    /** Strona A gra od początku, ostatni odczyt przed chwilą. */
    private fun play() {
        on(SessionEvent.Start(side(0), 0, 0, QUIET))
        on(SessionEvent.DeviceFound(device(USER_VOLUME)))
        on(SessionEvent.CommandDone)
        read(playback(progressMs = 0, isPlaying = false))
        on(SessionEvent.CommandDone)
        read(playback(progressMs = 0))
        assertEquals(Mode.PLAYING, (session.state as SessionState.Active).mode)
        assertNull(session.sent)
    }

    @Test
    fun `odczyt wyslany przed poleceniem a otrzymany po nim jest pomijany`() {
        play()
        nowMs += 5_000
        val sentBeforePause = nowMs
        assertEquals(listOf(Command.Pause(PHONE)), on(SessionEvent.Pause, afterMs = 100))
        val waiting = session
        read(playback(progressMs = 5_000), sentBeforePause)
        assertEquals(waiting, session)

        on(SessionEvent.CommandDone, afterMs = 100)
        val answered = session
        read(playback(progressMs = 5_000), sentBeforePause)
        assertEquals(answered, session)
    }

    @Test
    fun `stary stan zgloszony po poleceniu nie jest reczna zmiana`() {
        play()
        on(SessionEvent.Pause, afterMs = 5_000)
        on(SessionEvent.CommandDone, afterMs = 100)
        repeat(9) {
            nowMs += 1_000
            assertEquals(emptyList<SessionEffect>(), read(playback(progressMs = 5_000L + it * 1_000)))
            assertEquals(Mode.PAUSED, (session.state as SessionState.Active).mode)
        }
        nowMs += 500
        read(playback(progressMs = 5_200, isPlaying = false))
        assertNull(session.sent)
        assertEquals(5_200, (session.state as SessionState.Active).offsetMs)
    }

    @Test
    fun `odczyty dostarczone w odwrotnej kolejnosci nie cofaja stanu`() {
        play()
        nowMs += 20_000
        read(playback(progressMs = 20_000))
        val newest = session
        read(playback(progressMs = 5_000), sentAtMs = nowMs - 15_000)
        assertEquals(newest, session)
    }

    @Test
    fun `jeden dziwny odczyt nie konczy sesji a dwa z rzedu tak`() {
        play()
        nowMs += 5_000
        read(null)
        nowMs += 2_000
        read(playback(progressMs = 7_000))
        assertEquals(false, session.suspected)

        nowMs += 5_000
        read(null)
        nowMs += 2_000
        assertEquals(listOf(Command.SetVolume(PHONE, USER_VOLUME)), read(null))
        assertEquals(SessionState.Ended(side(0), EndReason.HandedOver(ManualChange.STOPPED)), session.state)
    }

    @Test
    fun `zaciecie bufora nie wyglada na przewijanie`() {
        play()
        nowMs += 5_000
        read(playback(progressMs = 5_000))
        nowMs += 60_000
        read(playback(progressMs = 5_100))
        nowMs += 5_000
        read(playback(progressMs = 10_100))
        assertEquals(false, session.suspected)
        assertEquals(Mode.PLAYING, (session.state as SessionState.Active).mode)
    }

    @Test
    fun `dwa polecenia nigdy nie sa w drodze naraz`() {
        play()
        assertEquals(listOf(Command.Pause(PHONE)), on(SessionEvent.Pause, afterMs = 5_000))
        assertEquals(emptyList<SessionEffect>(), on(SessionEvent.Resume))
        assertEquals(emptyList<SessionEffect>(), on(SessionEvent.CommandDone))
        assertEquals(listOf(Command.Resume(PHONE)), read(playback(progressMs = 5_000, isPlaying = false)))
    }

    @Test
    fun `wznowienie po pauzie nie rusza cudzej muzyki`() {
        play()
        on(SessionEvent.Pause, afterMs = 5_000)
        on(SessionEvent.Resume)
        on(SessionEvent.CommandDone)
        val stopped = playback(OTHER_MUSIC[0], progressMs = 1_000, isPlaying = false)
        assertEquals(emptyList<SessionEffect>(), read(stopped))
        assertEquals(listOf(Command.SetVolume(PHONE, USER_VOLUME)), read(stopped))
        assertEquals(SessionState.Ended(side(0), EndReason.HandedOver(ManualChange.OTHER_MUSIC)), session.state)
    }

    @Test
    fun `pauza cofnieta przed potwierdzeniem startu nie przesuwa zegara`() {
        on(SessionEvent.Start(side(0), 0, 0, QUIET))
        found()
        on(SessionEvent.CommandFailed(noNetwork()))
        on(SessionEvent.Pause, afterMs = 60_000)
        on(SessionEvent.Resume, afterMs = 1_000)
        read(playback(progressMs = 61_000))
        assertEquals(false, session.suspected)
        assertEquals(TrackPosition(0, 61_000), (session.state as SessionState.Active).positionAt(nowMs))
    }

    @Test
    fun `recznie zmieniona i cofnieta glosnosc nie jest juz nasza`() {
        play()
        nowMs += 5_000
        read(playback(progressMs = 5_000, volume = 60))
        nowMs += 5_000
        read(playback(progressMs = 10_000, volume = QUIET))
        assertEquals(listOf(Command.Pause(PHONE)), on(SessionEvent.End))
        on(SessionEvent.CommandDone)
        assertEquals(emptyList<SessionEffect>(), read(playback(progressMs = 10_000, isPlaying = false)))
        assertNull(session.nextReadAtMs)
    }

    @Test
    fun `ten sam utwor dwa razy na stronie nie myli miejsca`() {
        val reprise = side(0).copy(sides = listOf(SIDE_A.copy(tracks = SIDE_A.tracks + SIDE_A.tracks[0])))
        on(SessionEvent.Start(reprise, 3, 0, QUIET))
        found()
        on(SessionEvent.CommandDone)
        read(playback(progressMs = 0))
        nowMs += 5_000
        read(playback(progressMs = 5_000))
        assertEquals(TrackPosition(3, 5_000), (session.state as SessionState.Active).positionAt(nowMs))
    }

    @Test
    fun `losowanie ktorego Spotify nie wylaczylo mimo zgody nie blokuje strony ani pauzy`() {
        on(SessionEvent.Start(side(0), 0, 0, QUIET))
        found()
        on(SessionEvent.CommandDone)
        val shuffling = playback(progressMs = 0).copy(isShuffling = true)
        assertEquals(listOf(Command.DisableShuffle(PHONE)), read(shuffling))
        on(SessionEvent.CommandDone)
        repeat(9) {
            nowMs += 1_000
            assertEquals(emptyList<SessionEffect>(), read(shuffling.copy(progressMs = (it + 1) * 1_000L)))
            assertEquals(Mode.PLAYING, (session.state as SessionState.Active).mode)
        }
        on(SessionEvent.Pause)
        nowMs += 1_000
        assertEquals(listOf(Command.Pause(PHONE)), read(shuffling.copy(progressMs = 10_000)))
    }

    @Test
    fun `zapis glosnosci wyprzedza sciszenie a kasowanie czeka na odczyt`() {
        val saved = SavedVolume(PHONE, USER_VOLUME, QUIET)
        on(SessionEvent.Start(side(0), 0, 0, QUIET))
        val lower = Command.SetVolume(PHONE, QUIET, previous = USER_VOLUME)
        assertEquals(listOf(SaveVolume(saved), lower), on(SessionEvent.DeviceFound(device(USER_VOLUME))))
        on(SessionEvent.End)
        on(SessionEvent.CommandDone)
        assertEquals(listOf(Command.SetVolume(PHONE, USER_VOLUME)), read(playback(progressMs = 0, isPlaying = false)))
        assertEquals(emptyList<SessionEffect>(), on(SessionEvent.CommandDone))
        assertEquals(emptyList<SessionEffect>(), read(playback(progressMs = 0, isPlaying = false)))
        val restored = playback(progressMs = 0, isPlaying = false, volume = USER_VOLUME)
        assertEquals(listOf(SaveVolume(null)), read(restored))
        assertEquals(false, session.isBusy)
    }

    @Test
    fun `nizsza glosnosc sesji niz we wpisie nie gubi glosnosci uzytkownika`() {
        session = Session(remembered = SavedVolume(PHONE, USER_VOLUME, QUIET))
        on(SessionEvent.Start(side(0), 0, 0, volumePercent = 10))
        val lower = Command.SetVolume(PHONE, 10, previous = USER_VOLUME)
        assertEquals(
            listOf(SaveVolume(SavedVolume(PHONE, USER_VOLUME, 10)), lower),
            on(SessionEvent.DeviceFound(device(QUIET))),
        )
    }

    @Test
    fun `urzadzenie bez podanej glosnosci nie kasuje wpisu`() {
        val saved = SavedVolume(PHONE, USER_VOLUME, QUIET)
        session = Session(remembered = saved)
        on(SessionEvent.Launched)
        val silent = PlaybackState(device().copy(volumePercent = null), isPlaying = false, track = null, progressMs = 0)
        assertEquals(emptyList<SessionEffect>(), read(silent))
        assertEquals(saved, session.savedVolume)
        assertEquals(false, session.isBusy)
    }

    @Test
    fun `zdarzenia bez sesji nic nie robia`() {
        val events = listOf(
            SessionEvent.Launched, SessionEvent.Pause, SessionEvent.Resume, SessionEvent.End, SessionEvent.CommandDone,
        )
        for (event in events) {
            assertEquals(emptyList<SessionEffect>(), on(event))
        }
        read(playback(progressMs = 0))
        assertEquals(SessionState.Idle, session.state)
        assertNull(session.nextReadAtMs)
    }
}
