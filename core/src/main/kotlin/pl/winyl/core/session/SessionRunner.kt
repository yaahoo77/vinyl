package pl.winyl.core.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer

/**
 * Prowadzi sesję tak długo, jak żyje [scope]. Anulowanie [scope] przerywa też zapytania w toku
 * i niczego nie sprząta: żeby zatrzymać muzykę i przywrócić głośność, trzeba wcześniej wywołać [end].
 *
 * [nowMs] musi być zegarem monotonicznym, który nie staje w uśpieniu (na Androidzie `SystemClock.elapsedRealtime`).
 * [onSideListened] dostaje stronę, której zagrała co najmniej połowa; najwyżej raz na odsłuch.
 */
class SessionRunner(
    scope: CoroutineScope,
    private val player: SpotifyPlayer,
    private val nowMs: () -> Long,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val onSideListened: suspend (Album, Side) -> Unit,
) {
    private val events = Channel<SessionEvent>(Channel.UNLIMITED)
    private val mutableState = MutableStateFlow<SessionState>(SessionState.Idle)

    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    init {
        scope.launch { processEvents() }
    }

    /** Puszcza stronę od wybranego miejsca do jej końca. [volumePercent] to głośność na czas sesji. */
    fun start(selection: Selection, volumePercent: Int, trackIndex: Int = 0, positionMs: Long = 0) {
        events.trySend(SessionEvent.Start(selection, trackIndex, positionMs, volumePercent))
    }

    fun pause() {
        events.trySend(SessionEvent.Pause)
    }

    fun resume() {
        events.trySend(SessionEvent.Resume)
    }

    fun end() {
        events.trySend(SessionEvent.End)
    }

    private suspend fun processEvents() = coroutineScope {
        var session = Session()
        var isReading = false
        var timer: Job? = null
        for (event in events) {
            val now = nowMs()
            if (event is SessionEvent.StateRead || event is SessionEvent.ReadFailed) isReading = false

            val step = session.on(event, now)
            session = step.session
            mutableState.value = session.state
            for (effect in step.effects) launch { perform(effect) }

            timer?.cancel()
            val readAt = session.nextReadAtMs
            if (readAt != null && !isReading) {
                if (readAt <= now) {
                    isReading = true
                    launch { events.send(readState()) }
                } else {
                    timer = launch {
                        sleep(readAt - now)
                        events.send(SessionEvent.ReadDue)
                    }
                }
            }
        }
    }

    private suspend fun readState(): SessionEvent {
        val sentAt = nowMs()
        return try {
            SessionEvent.StateRead(player.state(), sentAt)
        } catch (e: SpotifyException) {
            SessionEvent.ReadFailed(e, sentAt)
        }
    }

    private suspend fun perform(effect: SessionEffect) {
        when (effect) {
            is SideListened -> onSideListened(effect.album, effect.side)
            is Command -> events.send(
                try {
                    send(effect)
                } catch (e: SpotifyException) {
                    SessionEvent.CommandFailed(e)
                },
            )
        }
    }

    private suspend fun send(command: Command): SessionEvent {
        val deviceId = command.deviceId
        when (command) {
            is Command.FindDevice -> return SessionEvent.DeviceFound(player.devices().find { it.id == deviceId })
            is Command.SetVolume -> player.setVolume(deviceId, command.percent)
            is Command.Play -> player.play(deviceId, command.trackUris, command.positionMs)
            is Command.Pause -> player.pause(deviceId)
            is Command.Resume -> player.resume(deviceId)
        }
        return SessionEvent.CommandDone
    }
}
