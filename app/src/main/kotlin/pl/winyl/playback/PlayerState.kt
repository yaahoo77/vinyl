package pl.winyl.playback

import pl.winyl.core.Side
import pl.winyl.core.session.EndReason
import pl.winyl.core.session.ManualChange
import pl.winyl.core.session.Mode
import pl.winyl.core.session.Selection
import pl.winyl.core.session.SessionState
import pl.winyl.core.session.TrackPosition
import pl.winyl.spotify.toProblem
import pl.winyl.ui.PlayerStatus
import pl.winyl.ui.PlayerUi
import pl.winyl.ui.Problem

/** Null, gdy nie ma czego pokazać w odtwarzaczu. */
fun PlaybackSnapshot.toPlayerUi(): PlayerUi? = when (state) {
    PlaybackState.Idle -> null
    is PlaybackState.Preparing ->
        state.request.toUi(if (state.isOpeningSpotify) PlayerStatus.OPENING_SPOTIFY else PlayerStatus.STARTING)
    is PlaybackState.NotPrepared -> state.request.toUi(PlayerStatus.FAILED, state.problem)
    is PlaybackState.InSession -> state.session.toUi(nowMs, state.lastActive)
}

private fun PlayRequest.toUi(status: PlayerStatus, problem: Problem? = null) =
    playerUi(album.title, album.artist, album.coverUrl, side, TrackPosition(trackIndex, positionMs), status, problem)

private fun SessionState.toUi(nowMs: Long, lastActive: SessionState.Active?): PlayerUi? = when (this) {
    SessionState.Idle -> null
    is SessionState.Active -> selection.toUi(
        position = positionAt(nowMs),
        status = when (mode) {
            Mode.STARTING -> PlayerStatus.STARTING
            Mode.PLAYING -> PlayerStatus.PLAYING
            Mode.PAUSED -> PlayerStatus.PAUSED
        },
        problem = problem?.toProblem(),
    )
    is SessionState.SideFinished -> {
        val last = selection.side.tracks.lastIndex
        selection.toUi(TrackPosition(last, selection.side.tracks[last].durationMs), PlayerStatus.SIDE_FINISHED)
            .copy(nextSide = selection.nextSide?.side?.letter)
    }
    is SessionState.Ended -> reason.toStatus()?.let { status ->
        selection.toUi(
            position = lastActive?.positionAt(lastActive.measuredAtMs) ?: TrackPosition(0, 0),
            status = status,
            problem = (reason as? EndReason.Failed)?.error?.toProblem(),
        )
    }
}

private fun EndReason.toStatus(): PlayerStatus? = when (this) {
    EndReason.ByUser -> null
    EndReason.NotStarted -> PlayerStatus.NOT_STARTED
    is EndReason.Failed -> PlayerStatus.FAILED
    is EndReason.HandedOver -> when (change) {
        ManualChange.STOPPED -> PlayerStatus.STOPPED_IN_SPOTIFY
        ManualChange.OTHER_MUSIC -> PlayerStatus.OTHER_MUSIC
        ManualChange.SEEKED -> PlayerStatus.SEEKED
        ManualChange.OTHER_DEVICE -> PlayerStatus.OTHER_DEVICE
    }
}

private fun Selection.toUi(position: TrackPosition, status: PlayerStatus, problem: Problem? = null) =
    playerUi(album.title, album.artist, album.coverUrl, side, position, status, problem)

private fun playerUi(
    albumTitle: String,
    artist: String,
    coverUrl: String?,
    side: Side,
    position: TrackPosition,
    status: PlayerStatus,
    problem: Problem?,
): PlayerUi {
    val track = side.tracks[position.trackIndex]
    return PlayerUi(
        trackTitle = track.title,
        artist = artist,
        albumTitle = albumTitle,
        coverUrl = coverUrl,
        side = side.letter,
        trackNumber = position.trackIndex + 1,
        trackCount = side.tracks.size,
        positionMs = position.positionMs,
        durationMs = track.durationMs,
        status = status,
        problem = problem,
    )
}
