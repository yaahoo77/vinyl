package pl.winyl.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.SpotifyException
import pl.winyl.core.session.EndReason
import pl.winyl.core.session.Mode
import pl.winyl.core.session.Selection
import pl.winyl.core.session.SessionState
import pl.winyl.core.session.SidePlan
import pl.winyl.data.Record
import pl.winyl.playback.PlaybackSnapshot
import pl.winyl.playback.PlaybackState

class PlayerModelTest {
    private val album = Mocks.album
    private val selection = Selection(album, Mocks.plan.sides, Mocks.plan.sides.lastIndex, "p")

    private fun ui(
        session: SessionState,
        records: List<Record> = emptyList(),
        isLoggedIn: Boolean = true,
        following: FollowUi? = null,
    ) = playerUi(PlaybackSnapshot(PlaybackState.InSession(session), 0), records, LoginUi(isLoggedIn), following)!!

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
    fun `mikrofon można włączyć tylko przy nauczonej stronie, której jeszcze nie słucha`() {
        val playing = SessionState.Active(selection, Mode.PLAYING, offsetMs = 0, measuredAtMs = 0)
        val record = Record(album, Mocks.plan, addedAtMs = 0, plays = emptyList())
        assertFalse(ui(playing, listOf(record)).canListen)

        val learned = record.copy(learned = mapOf(selection.side.letter to selection.side.tracks.map { 0L }))
        assertTrue(ui(playing, listOf(learned)).canListen)
        assertFalse(ui(playing, listOf(learned), following = FollowUi.TOGETHER).canListen)
    }

    @Test
    fun `po ponownym połączeniu konta odtwarzacz nie prosi już o logowanie`() {
        val ended = SessionState.Ended(selection, EndReason.Failed(SpotifyException.LoginRequired()))
        assertEquals(Problem.LoginRequired, ui(ended, isLoggedIn = false).problem)
        assertEquals(PlayerStatus.RECONNECTED, ui(ended).status)
        assertNull(ui(ended).problem)
    }
}
