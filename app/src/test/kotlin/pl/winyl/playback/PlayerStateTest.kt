package pl.winyl.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.winyl.core.Album
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track
import pl.winyl.core.session.EndReason
import pl.winyl.core.session.ManualChange
import pl.winyl.core.session.Mode
import pl.winyl.core.session.Selection
import pl.winyl.core.session.SessionState
import pl.winyl.core.session.SidePlan
import pl.winyl.ui.PlayerStatus
import pl.winyl.ui.PlayerUi
import pl.winyl.ui.Problem

class PlayerStateTest {
    private val tracks = (1..4).map { Track("t$it", "Utwór $it", it * 60_000L) }
    private val album = Album("a", "spotify:album:a", "Płyta", "Zespół", "1980", null, tracks)
    private val sides = SidePlan(tracks, listOf('A', 'A', 'B', 'B')).sides
    private val sideA = Selection(album, sides, sideIndex = 0, deviceId = "p")

    private fun ui(session: SessionState, nowMs: Long = 0): PlayerUi? =
        PlaybackSnapshot(PlaybackState.InSession(session), nowMs).toPlayerUi()

    private fun ended(reason: EndReason) = ui(SessionState.Ended(sideA, reason))

    @Test
    fun `pasek przechodzi do następnego utworu razem z zegarem`() {
        val playing = SessionState.Active(sideA, Mode.PLAYING, offsetMs = 50_000, measuredAtMs = 1_000)
        val before = ui(playing, nowMs = 2_000)!!
        assertEquals(1, before.trackNumber)
        assertEquals(51_000L, before.positionMs)
        val after = ui(playing, nowMs = 21_000)!!
        assertEquals(2, after.trackNumber)
        assertEquals("Utwór 2", after.trackTitle)
        assertEquals(10_000L, after.positionMs)
        assertEquals(120_000L, after.durationMs)
    }

    @Test
    fun `na pauzie pasek stoi`() {
        val paused = SessionState.Active(sideA, Mode.PAUSED, offsetMs = 50_000, measuredAtMs = 0)
        assertEquals(50_000L, ui(paused, nowMs = 100_000)!!.positionMs)
        assertEquals(PlayerStatus.PAUSED, ui(paused)!!.status)
    }

    @Test
    fun `chwilowy brak sieci nie przerywa grania na ekranie`() {
        val problem = SpotifyException.NoNetwork(Exception())
        val state = ui(SessionState.Active(sideA, Mode.PLAYING, 0, 0, problem))!!
        assertEquals(PlayerStatus.PLAYING, state.status)
        assertEquals(Problem.NO_NETWORK, state.problem)
    }

    @Test
    fun `po stronie A proponuje B, a po ostatniej nic`() {
        assertEquals('B', ui(SessionState.SideFinished(sideA))!!.nextSide)
        assertNull(ui(SessionState.SideFinished(sideA.copy(sideIndex = 1)))!!.nextSide)
    }

    @Test
    fun `powody zakończenia`() {
        assertNull(ended(EndReason.ByUser))
        assertEquals(PlayerStatus.NOT_STARTED, ended(EndReason.NotStarted)!!.status)
        assertEquals(PlayerStatus.OTHER_MUSIC, ended(EndReason.HandedOver(ManualChange.OTHER_MUSIC))!!.status)
        val failed = ended(EndReason.Failed(SpotifyException.PremiumRequired()))!!
        assertEquals(PlayerStatus.FAILED, failed.status)
        assertEquals(Problem.PREMIUM_REQUIRED, failed.problem)
    }

    @Test
    fun `po przejęciu sterowania zostaje ostatnio grany utwór`() {
        val last = SessionState.Active(sideA, Mode.PLAYING, offsetMs = 90_000, measuredAtMs = 500_000)
        val stopped = SessionState.Ended(sideA, EndReason.HandedOver(ManualChange.STOPPED))
        val ui = PlaybackSnapshot(PlaybackState.InSession(stopped, last), nowMs = 900_000).toPlayerUi()!!
        assertEquals("Utwór 2", ui.trackTitle)
    }

    @Test
    fun `przygotowanie pokazuje wybrany utwór`() {
        val request = PlayRequest(album, sides, sideIndex = 1, trackIndex = 1)
        val preparing = PlaybackSnapshot(PlaybackState.Preparing(request, isOpeningSpotify = true), 0).toPlayerUi()!!
        assertEquals("Utwór 4", preparing.trackTitle)
        assertEquals('B', preparing.side)
        assertEquals(PlayerStatus.OPENING_SPOTIFY, preparing.status)
        assertNull(PlaybackSnapshot(PlaybackState.Idle, 0).toPlayerUi())
    }
}
