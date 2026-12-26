package pl.winyl.core.session

import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyException

private const val PLAYING_READ_MS = 5_000L
private const val PAUSED_READ_MS = 30_000L
private const val CONFIRM_READ_MS = 500L
private const val RECHECK_READ_MS = 2_000L
private const val WATCH_READ_MS = 3_000L

/** Odczyt tuż po wyliczonym końcu strony, żeby autoodtwarzanie grało jak najkrócej. */
private const val AFTER_END_READ_MS = 1_000L

/** Tak długo po poleceniu Spotify może jeszcze zgłaszać poprzedni stan. */
private const val CONFIRM_MS = 10_000L

/** Tak długo po ciszy na końcu strony Spotify może jeszcze samo włączyć podobne utwory. */
private const val WATCH_MS = 10_000L

private const val MIN_BACKOFF_MS = 5_000L
private const val MAX_BACKOFF_MS = 15_000L

internal data class Step(val session: Session, val effects: List<SessionEffect>)

/** Wysłane polecenie. [confirmUntilMs] jest null, dopóki Spotify nie odpowie. */
internal data class Sent(val command: Command, val expected: SessionState, val confirmUntilMs: Long? = null) {
    fun isVisibleIn(playback: PlaybackState?, nowMs: Long): Boolean {
        val elsewhere = playback.isElsewhere(command.deviceId)
        return when (command) {
            is Command.SetVolume ->
                elsewhere || playback?.device?.volumePercent?.isCloseTo(command.percent) ?: true
            is Command.Pause -> elsewhere || playback?.isPlaying != true
            is Command.Play, is Command.Resume ->
                !elsewhere && playback?.isPlaying == true &&
                    (expected as? SessionState.Active)?.continuedBy(playback, nowMs, START_TOLERANCE_MS) != null
            is Command.FindDevice -> true
        }
    }
}

/**
 * Maszyna stanów sesji: [on] zamienia stan i zdarzenie na nowy stan i efekty, bez IO i bez zegara.
 *
 * Player API nie gwarantuje kolejności poleceń, więc naraz jest wysłane najwyżej jedno ([sent]),
 * a następne z [queue] rusza dopiero, gdy skutek poprzedniego widać w odczycie albo minie [CONFIRM_MS].
 */
internal data class Session(
    val state: SessionState = SessionState.Idle,
    val queue: List<Command> = emptyList(),
    val sent: Sent? = null,
    val lowered: LoweredVolume? = null,
    /** Urządzenie, na którym może grać muzyka włączona przez nas. */
    val playingOn: String? = null,
    /** Kiedy strona ucichła; ustawione tylko przez czas, w którym może jeszcze ruszyć autoodtwarzanie. */
    val finishedAtMs: Long? = null,
    /** Ostatni odczyt wyglądał na ręczną zmianę. O oddaniu sterowania decyduje drugi z rzędu. */
    val suspected: Boolean = false,
    val listenedMs: Long = 0,
    /** Odczyt wysłany wcześniej opisuje świat sprzed ostatniego polecenia lub odczytu. */
    val freshAfterMs: Long = Long.MIN_VALUE,
    val lastContactMs: Long = 0,
    val backoffMs: Long = 0,
) {
    /** Kiedy odczytać stan Spotify; null, gdy nie ma po co. */
    val nextReadAtMs: Long?
        get() {
            val active = state as? SessionState.Active
            val interval = when {
                isAwaitingResponse -> return null
                sent != null -> CONFIRM_READ_MS
                finishedAtMs != null -> WATCH_READ_MS
                active == null -> if (lowered != null || playingOn != null) CONFIRM_READ_MS else return null
                suspected -> RECHECK_READ_MS
                active.mode == Mode.PAUSED -> PAUSED_READ_MS
                else -> (active.endsAtMs + AFTER_END_READ_MS - lastContactMs).coerceIn(RECHECK_READ_MS, PLAYING_READ_MS)
            }
            return lastContactMs + maxOf(interval, backoffMs)
        }

    private val isAwaitingResponse get() = sent != null && sent.confirmUntilMs == null
    private val isStartQueued get() = queue.any { it is Command.FindDevice || it is Command.Play }

    fun on(event: SessionEvent, nowMs: Long): Step {
        val handled = when (event) {
            is SessionEvent.Start -> start(event, nowMs)
            SessionEvent.Pause -> pause(nowMs)
            SessionEvent.Resume -> resume(nowMs)
            SessionEvent.End -> end()
            SessionEvent.ReadDue -> this
            is SessionEvent.StateRead -> stateRead(event, nowMs)
            is SessionEvent.ReadFailed -> readFailed(event, nowMs)
            is SessionEvent.DeviceFound -> deviceFound(event.device, nowMs)
            SessionEvent.CommandDone -> commandDone(nowMs)
            is SessionEvent.CommandFailed -> commandFailed(event.error, nowMs)
        }
        val command = handled.nextCommand()
        val next = if (command == null) handled else handled.afterSending(command, nowMs)
        return Step(next, listOfNotNull(command, next.listenedSince(this)))
    }

    private fun start(event: SessionEvent.Start, nowMs: Long): Session {
        val selection = event.selection
        val deviceId = selection.deviceId
        val previous = (state as? SessionState.Active)?.selection
        val lastMs = (selection.side.tracks[event.trackIndex].durationMs - 1).coerceAtLeast(0)
        val offsetMs = selection.side.startOf(event.trackIndex) + event.positionMs.coerceIn(0, lastMs)
        val starting = SessionState.Active(selection, Mode.STARTING, offsetMs, nowMs)

        val search = Command.FindDevice(deviceId, event.volumePercent)
        val queuedSearch = queue.indexOfFirst { it is Command.FindDevice && it.deviceId == deviceId }
        val sentCommand = sent?.command
        return copy(
            state = starting,
            queue = when {
                // Odpowiedź na wysłane już szukanie uruchomi bieżący wybór.
                sentCommand is Command.FindDevice && sentCommand.deviceId == deviceId -> emptyList()
                queuedSearch >= 0 -> queue.take(queuedSearch + 1)
                deviceId == lowered?.deviceId || deviceId == previous?.deviceId ->
                    queue.filterIsInstance<Command.SetVolume>() + starting.playCommand()
                else -> listOfNotNull(playingOn?.takeIf { it != deviceId }?.let(Command::Pause), search)
            },
            finishedAtMs = null,
            suspected = false,
            listenedMs = if (previous?.isSameSideAs(selection) == true) listenedMs else 0,
        )
    }

    private fun deviceFound(device: Device?, nowMs: Long): Session {
        val search = sent?.command as? Command.FindDevice ?: return this
        val answered = copy(sent = null, lastContactMs = nowMs, freshAfterMs = nowMs)
        val active = state as? SessionState.Active
        if (active?.selection?.deviceId != search.deviceId) return answered
        if (device == null || device.isRestricted) return answered.fail(SpotifyException.DeviceUnavailable())

        val volume = device.volumePercent
        val lower = if (device.supportsVolume && volume != null && volume > search.volumePercent + SAME_VOLUME_PERCENT) {
            Command.SetVolume(device.id, search.volumePercent, previous = volume)
        } else {
            null
        }
        val play = active.playCommand()
        // Głośność w Web API dotyczy bieżącego urządzenia, więc nieaktywne trzeba najpierw obudzić odtwarzaniem.
        val commands = if (device.isActive) listOfNotNull(lower, play) else listOfNotNull(play, lower)
        return answered.copy(queue = commands + queue)
    }

    private fun pause(nowMs: Long): Session {
        val active = state as? SessionState.Active ?: return this
        if (active.mode == Mode.PAUSED) return this
        if (queue.lastOrNull() is Command.Resume) {
            return copy(queue = queue.dropLast(1), state = active.copy(mode = Mode.PAUSED))
        }
        val paused = active.copy(mode = Mode.PAUSED)
        // Szacunek nie zastąpi odczytu za granicą utworów (przesuwa ją przenikanie) ani przed potwierdzeniem startu.
        val isReliable = active.mode == Mode.PLAYING &&
            active.positionAt(nowMs).trackIndex == paused.positionAt(nowMs).trackIndex
        return copy(
            queue = queue + Command.Pause(active.selection.deviceId),
            state = if (isReliable) paused.copy(offsetMs = active.offsetAt(nowMs), measuredAtMs = nowMs) else paused,
        )
    }

    private fun resume(nowMs: Long): Session {
        val active = state as? SessionState.Active ?: return this
        if (active.mode != Mode.PAUSED) return this
        if (queue.lastOrNull() is Command.Pause) {
            val isStarting = isStartQueued || sent?.command is Command.Play || sent?.command is Command.FindDevice
            val mode = if (isStarting) Mode.STARTING else Mode.PLAYING
            return copy(queue = queue.dropLast(1), state = active.copy(mode = mode))
        }
        // Dopóki pauza jest niepotwierdzona, muzyka mogła przez cały ten czas grać.
        val mayStillPlay = sent?.command is Command.Pause
        return copy(
            queue = queue + Command.Resume(active.selection.deviceId),
            state = active.copy(mode = Mode.PLAYING, measuredAtMs = if (mayStillPlay) active.measuredAtMs else nowMs),
        )
    }

    private fun end(): Session = when (state) {
        is SessionState.Active -> close(SessionState.Ended(state.selection, EndReason.ByUser))
            .copy(queue = listOfNotNull(playingOn?.let(Command::Pause)))
        is SessionState.SideFinished -> copy(state = SessionState.Ended(state.selection, EndReason.ByUser))
        else -> this
    }

    private fun commandDone(nowMs: Long): Session = copy(
        sent = sent?.copy(confirmUntilMs = nowMs + CONFIRM_MS),
        lastContactMs = nowMs,
        freshAfterMs = nowMs,
    )

    private fun commandFailed(error: SpotifyException, nowMs: Long): Session {
        val command = sent?.command ?: return this
        val answered = copy(
            sent = null,
            lastContactMs = nowMs,
            freshAfterMs = nowMs,
            backoffMs = if (error is SpotifyException.RateLimited) backoffAfter(error) else backoffMs,
        )
        val active = state as? SessionState.Active
        val isRefusal = error is SpotifyException.Http || error is SpotifyException.DeviceUnavailable
        return when {
            error.isFinal -> abandon(error)
            active == null -> answered.copy(
                queue = emptyList(),
                state = if (command is Command.Pause && !isRefusal) state.failed(error) else state,
            )
            command is Command.FindDevice -> answered.fail(error)
            isStartQueued -> if (isRefusal) answered else answered.fail(error)
            command is Command.SetVolume -> answered
            // Nie wiadomo, czy polecenie dotarło. Rozstrzygnie pierwszy udany odczyt.
            error is SpotifyException.NoNetwork ->
                answered.copy(sent = sent.copy(confirmUntilMs = nowMs), state = active.copy(problem = error))
            command is Command.Play -> answered.fail(error)
            else -> answered.undo(command, active.copy(problem = error))
        }
    }

    private fun readFailed(event: SessionEvent.ReadFailed, nowMs: Long): Session {
        if (isOutdated(event.sentAtMs)) return this
        val error = event.error
        val waiting = copy(lastContactMs = nowMs, backoffMs = backoffAfter(error))
        return when {
            error.isFinal -> abandon(error)
            // Bez sieci start odkładałby się w nieskończoność, a płyta kręci się dalej.
            isStartQueued -> waiting.fail(error)
            state is SessionState.Active -> waiting.copy(state = state.copy(problem = error))
            error is SpotifyException.NoNetwork || error is SpotifyException.RateLimited -> waiting
            else -> Session(state)
        }
    }

    private fun stateRead(event: SessionEvent.StateRead, nowMs: Long): Session {
        if (isOutdated(event.sentAtMs)) return this
        val fresh = copy(
            state = if (state is SessionState.Active) state.copy(problem = null) else state,
            lowered = lowered?.observe(event.playback?.device),
            freshAfterMs = event.sentAtMs,
            lastContactMs = nowMs,
            backoffMs = 0,
        )
        if (sent == null) return fresh.follow(event, nowMs)

        val isConfirmed = sent.isVisibleIn(event.playback, nowMs)
        if (!isConfirmed && nowMs < (sent.confirmUntilMs ?: nowMs)) return fresh
        val settled = fresh.settle(sent.command, isConfirmed, event, nowMs)
        return if (settled.queue.isEmpty()) settled.follow(event, nowMs) else settled
    }

    private fun isOutdated(readSentAtMs: Long) = isAwaitingResponse || readSentAtMs < freshAfterMs

    private fun settle(command: Command, isConfirmed: Boolean, read: SessionEvent.StateRead, nowMs: Long): Session {
        val settled = copy(sent = null, playingOn = playingOn.takeUnless { command is Command.Pause && isConfirmed })
        return when {
            state !is SessionState.Active ->
                // Muzyka już stoi, a Spotify odrzuca pauzę wysłaną po raz drugi.
                if (read.playback?.isPlaying == true) settled else settled.copy(queue = emptyList())
            isStartQueued || command is Command.SetVolume -> settled
            isConfirmed -> {
                val offsetMs = state.continuedBy(read.playback, nowMs)
                val active = state.copy(mode = if (state.mode == Mode.STARTING) Mode.PLAYING else state.mode)
                when {
                    offsetMs != null -> settled.copy(state = active.copy(offsetMs = offsetMs, measuredAtMs = read.sentAtMs))
                    // Stanęło coś innego niż nasza strona, więc czekające wznowienie ruszyłoby cudzą muzykę.
                    command is Command.Pause -> settled.copy(queue = emptyList())
                    else -> settled.copy(state = active)
                }
            }
            command is Command.Play -> settled.close(SessionState.Ended(state.selection, EndReason.NotStarted))
            else -> settled.undo(command, state)
        }
    }

    private fun undo(command: Command, active: SessionState.Active) = copy(
        queue = emptyList(),
        state = active.copy(mode = if (command is Command.Pause) Mode.PLAYING else Mode.PAUSED),
    )

    /** Porównuje odczyt z tym, co powinno się dziać, gdy żadne nasze polecenie nie jest w toku. */
    private fun follow(read: SessionEvent.StateRead, nowMs: Long): Session {
        val active = state as? SessionState.Active ?: return tidyUp(read.playback, nowMs)
        val playback = read.playback
        val deviceId = active.selection.deviceId
        if (playback.isElsewhere(deviceId)) return suspectChange(active, playback, nowMs)

        if (playback?.isPlaying == true) {
            val offsetMs = active.continuedBy(playback, nowMs)
            return when {
                offsetMs != null -> copy(
                    state = active.copy(mode = Mode.PLAYING, offsetMs = offsetMs, measuredAtMs = read.sentAtMs),
                    playingOn = deviceId,
                    suspected = false,
                    listenedMs = listenedMs + (offsetMs - active.offsetMs).coerceAtLeast(0),
                )
                // Autoodtwarzanie podobnych utworów albo powtarzanie włączone w Spotify.
                playback.startedAround(active.endsAtMs, nowMs) ->
                    finishSide(active).copy(queue = listOf(Command.Pause(deviceId)))
                else -> suspectChange(active, playback, nowMs)
            }
        }
        val pausedMs = if (active.mode == Mode.PAUSED) active.pausedIn(playback) else null
        return when {
            pausedMs != null ->
                copy(state = active.copy(offsetMs = pausedMs, measuredAtMs = read.sentAtMs), suspected = false)
            nowMs >= active.endsAtMs - END_TOLERANCE_MS -> finishSide(active).copy(finishedAtMs = nowMs)
            else -> suspectChange(active, playback, nowMs)
        }
    }

    /**
     * Pojedynczy dziwny odczyt zdarza się przy zmianie utworu, a oddanie sterowania przywraca głośność
     * w trakcie płyty, dlatego dopiero drugi z rzędu kończy sesję.
     */
    private fun suspectChange(active: SessionState.Active, playback: PlaybackState?, nowMs: Long): Session {
        if (!suspected) return copy(suspected = true)
        val reason = EndReason.HandedOver(active.changeSeenIn(playback))
        return close(SessionState.Ended(active.selection, reason)).copy(playingOn = null).tidyUp(playback, nowMs)
    }

    private fun finishSide(active: SessionState.Active) = close(SessionState.SideFinished(active.selection)).copy(
        playingOn = null,
        listenedMs = listenedMs + active.selection.side.durationMs - active.offsetMs,
    )

    /** Po końcu strony lub sesji: zatrzymuje to, co sami włączyliśmy, i dopiero w ciszy przywraca głośność. */
    private fun tidyUp(playback: PlaybackState?, nowMs: Long): Session {
        val selection = state.selection ?: return this
        val isPlayingHere = playback?.isPlaying == true && !playback.isElsewhere(selection.deviceId)
        if (finishedAtMs != null) {
            if (isPlayingHere && playback?.startedAround(finishedAtMs, nowMs) == true) {
                return copy(queue = listOf(Command.Pause(selection.deviceId)), finishedAtMs = null)
            }
            if (playback?.isPlaying != true && nowMs < finishedAtMs + WATCH_MS) return this
        }
        val track = playback?.track
        if (isPlayingHere && playingOn == selection.deviceId && track != null && selection.album.tracks.any(track::isSameAs)) {
            return copy(queue = listOf(Command.Pause(playingOn)), playingOn = null, finishedAtMs = null)
        }
        return copy(queue = listOfNotNull(lowered?.restore()), lowered = null, playingOn = null, finishedAtMs = null)
    }

    private fun close(end: SessionState) = copy(state = end, queue = emptyList(), suspected = false)

    private fun fail(error: SpotifyException) = close(state.failed(error)).copy(sent = null)

    /** Po takim błędzie żadne zapytanie się nie uda, więc nie ma czego sprzątać. */
    private fun abandon(error: SpotifyException) =
        Session(if (state is SessionState.Active || playingOn != null) state.failed(error) else state)

    private fun backoffAfter(error: SpotifyException): Long {
        val backoffMs = (backoffMs * 2).coerceIn(MIN_BACKOFF_MS, MAX_BACKOFF_MS)
        return if (error is SpotifyException.RateLimited) maxOf(backoffMs, error.retryAfterSeconds * 1_000) else backoffMs
    }

    private fun nextCommand(): Command? {
        if (sent != null) return null
        val next = queue.firstOrNull()
        // Zmiana urządzenia: najpierw oddajemy głośność poprzedniemu.
        return (if (next is Command.FindDevice) lowered?.restore() else null) ?: next
    }

    private fun afterSending(command: Command, nowMs: Long): Session {
        val next = queue.first()
        val expected = if (command is Command.Play && state is SessionState.Active) state.copy(measuredAtMs = nowMs) else state
        return copy(
            state = expected,
            queue = if (command === next) queue.drop(1) else queue,
            sent = Sent(command, expected),
            lowered = when {
                next is Command.FindDevice -> null
                command is Command.SetVolume && command.previous != null ->
                    LoweredVolume(command.deviceId, command.previous, target = command.percent)
                else -> lowered
            },
            playingOn = if (command is Command.Play || command is Command.Resume) command.deviceId else playingOn,
        )
    }

    /** Odsłuch liczy się po zagraniu połowy strony, niezależnie od tego, jak skończy się sesja. */
    private fun listenedSince(before: Session): SideListened? {
        val selection = state.selection ?: return null
        val threshold = selection.side.durationMs / 2
        return if (before.listenedMs < threshold && listenedMs >= threshold) {
            SideListened(selection.album, selection.side)
        } else {
            null
        }
    }
}

private fun SessionState.Active.playCommand(): Command.Play {
    val position = selection.side.positionAt(offsetMs)
    val uris = selection.side.tracks.drop(position.trackIndex).map { it.uri }
    return Command.Play(selection.deviceId, uris, position.positionMs)
}

private fun Selection.isSameSideAs(other: Selection) =
    album.id == other.album.id && side.letter == other.side.letter

private fun SessionState.failed(error: SpotifyException): SessionState =
    selection?.let { SessionState.Ended(it, EndReason.Failed(error)) } ?: this

/** Bez działania użytkownika żadne następne zapytanie się nie uda. */
private val SpotifyException.isFinal: Boolean
    get() = this is SpotifyException.LoginRequired ||
        this is SpotifyException.PremiumRequired ||
        this is SpotifyException.QuotaExceeded
