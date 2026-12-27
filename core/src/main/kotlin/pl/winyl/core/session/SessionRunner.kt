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
 * i niczego nie sprząta: żeby zatrzymać muzykę i przywrócić głośność, trzeba wcześniej wywołać [end]
 * i poczekać, aż [isBusy] będzie false. Głośność nieprzywróconą przez zabity proces oddaje następny runner
 * na podstawie [volumeMemory].
 *
 * [nowMs] musi być zegarem monotonicznym, który nie staje w uśpieniu (na Androidzie `SystemClock.elapsedRealtime`).
 * [onSideListened] dostaje stronę, której zagrała co najmniej połowa; najwyżej raz na odsłuch.
 */
class SessionRunner(
    scope: CoroutineScope,
    private val player: SpotifyPlayer,
    private val volumeMemory: VolumeMemory,
    private val nowMs: () -> Long,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val onSideListened: suspend (Album, Side) -> Unit,
) {
    private val events = Channel<SessionEvent>(Channel.UNLIMITED)
    private val mutableState = MutableStateFlow<SessionState>(SessionState.Idle)
    private val mutableIsBusy = MutableStateFlow(false)
    private val mutableIsSettled = MutableStateFlow(true)

    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    /**
     * Sesja trwa albo jest jeszcze co po niej posprzątać; dopóki true, proces musi żyć. Zapala się przed
     * [SessionState.Active] i sam gaśnie, także bez sieci. Wyjątkiem jest pauza, która trwa, dopóki chce użytkownik.
     */
    val isBusy: StateFlow<Boolean> = mutableIsBusy.asStateFlow()

    /**
     * Żadne polecenie nie czeka ani nie jest w drodze, więc to, co mówi [state], słychać. Bez tego pauza w [state]
     * wyprzedza prawdziwą o parę sekund.
     */
    val isSettled: StateFlow<Boolean> = mutableIsSettled.asStateFlow()

    init {
        scope.launch { processEvents() }
    }

    /**
     * Puszcza stronę od wybranego miejsca do jej końca. [volumePercent] to głośność na czas sesji.
     *
     * [movingSinceMs] podaje, kiedy (według [nowMs]) płyta była w tym miejscu, jeśli gra dalej na gramofonie: Spotify
     * ruszy wtedy stamtąd, gdzie płyta będzie w chwili startu, a gdy strona zdąży się skończyć, nie ruszy wcale.
     */
    fun start(
        selection: Selection,
        volumePercent: Int,
        trackIndex: Int = 0,
        positionMs: Long = 0,
        movingSinceMs: Long? = null,
    ) {
        events.trySend(SessionEvent.Start(selection, trackIndex, positionMs, volumePercent, movingSinceMs))
    }

    /** Zmienia głośność trwającej sesji. Po niej i tak wraca głośność sprzed sesji. */
    fun setVolume(percent: Int) {
        events.trySend(SessionEvent.ChangeVolume(percent))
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
        var session = Session(remembered = volumeMemory.load())
        var event: SessionEvent = SessionEvent.Launched
        var isReading = false
        var timer: Job? = null
        while (true) {
            val now = nowMs()
            if (event is SessionEvent.StateRead || event is SessionEvent.ReadFailed) isReading = false

            val step = session.on(event, now)
            session = step.session
            // Dzięki tej kolejności nigdy nie widać trwającej sesji przy isBusy równym false.
            if (session.isBusy) mutableIsBusy.value = true
            if (!session.isSettled) mutableIsSettled.value = false
            mutableState.value = session.state
            mutableIsSettled.value = session.isSettled
            mutableIsBusy.value = session.isBusy
            for (effect in step.effects) {
                when (effect) {
                    is SaveVolume -> volumeMemory.save(effect.volume)
                    is SideListened -> launch { onSideListened(effect.album, effect.side) }
                    is Command -> launch { events.send(perform(effect)) }
                }
            }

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
            event = events.receive()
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

    private suspend fun perform(command: Command): SessionEvent =
        try {
            send(command)
        } catch (e: SpotifyException) {
            SessionEvent.CommandFailed(e)
        }

    private suspend fun send(command: Command): SessionEvent {
        val deviceId = command.deviceId
        when (command) {
            is Command.FindDevice -> return SessionEvent.DeviceFound(player.devices().find { it.id == deviceId })
            is Command.SetVolume -> player.setVolume(deviceId, command.percent)
            is Command.DisableShuffle -> player.disableShuffle(deviceId)
            is Command.DisableRepeat -> player.disableRepeat(deviceId)
            is Command.Play -> player.play(deviceId, command.trackUris, command.positionMs)
            is Command.Pause -> player.pause(deviceId)
            is Command.Resume -> player.resume(deviceId)
        }
        return SessionEvent.CommandDone
    }
}
