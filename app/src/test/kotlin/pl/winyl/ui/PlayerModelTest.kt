package pl.winyl.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.winyl.core.SpotifyException
import pl.winyl.core.session.EndReason
import pl.winyl.core.session.Selection
import pl.winyl.core.session.SessionState
import pl.winyl.core.session.SidePlan
import pl.winyl.data.Record
import pl.winyl.playback.PlaybackSnapshot
import pl.winyl.playback.PlaybackState

class PlayerModelTest {
    private val album = Mocks.album
    private val selection = Selection(album, Mocks.plan.sides, Mocks.plan.sides.lastIndex, "p")

    private fun ui(session: SessionState, records: List<Record> = emptyList(), isLoggedIn: Boolean = true) =
        playerUi(PlaybackSnapshot(PlaybackState.InSession(session), 0), records, LoginUi(isLoggedIn))!!

    @Test
    fun `po dołożeniu strony w trakcie grania pojawia się jako następna`() {
        val finished = SessionState.SideFinished(selection)
        assertNull(ui(finished).nextSide)

        val plan = Mocks.plan.assign(album.tracks.lastIndex, 'A' + Mocks.plan.sides.size)
        val record = Record(album, plan, addedAtMs = 0, plays = emptyList())
        assertEquals(plan.sides.last().letter, ui(finished, listOf(record)).nextSide)
        assertNull(ui(finished, listOf(record.copy(plan = SidePlan(album.tracks, album.tracks.map { 'A' })))).nextSide)
    }

    @Test
    fun `po ponownym połączeniu konta odtwarzacz nie prosi już o logowanie`() {
        val ended = SessionState.Ended(selection, EndReason.Failed(SpotifyException.LoginRequired()))
        assertEquals(Problem.LoginRequired, ui(ended, isLoggedIn = false).problem)
        assertEquals(PlayerStatus.RECONNECTED, ui(ended).status)
        assertNull(ui(ended).problem)
    }
}
