package pl.winyl.listening

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.listening.LearningResult
import pl.winyl.core.listening.Recognition
import pl.winyl.core.listening.Recognizer
import pl.winyl.core.listening.SideLearner
import pl.winyl.core.listening.placeOnSide
import pl.winyl.data.KnownSide
import pl.winyl.data.Library
import pl.winyl.data.Record
import pl.winyl.playback.PlayRequest
import pl.winyl.playback.Playback
import pl.winyl.ui.LearnState
import pl.winyl.ui.ListenUi
import pl.winyl.ui.MicProblem

/** Nauka jednej strony, trwająca albo zakończona. */
data class Learning(val album: Album, val side: Side, val state: LearnState)

/**
 * Wszystko, co używa mikrofonu: rozpoznawanie i nauka. Naraz działa najwyżej jedno. Stan zmienia się tylko
 * w dyspozytorze [scope] (jednowątkowym), więc po [stop] spóźniona porcja dźwięku nie może go przywrócić;
 * ciężkie obliczenia idą do [worker].
 */
class Listener(
    private val scope: CoroutineScope,
    private val library: Library,
    private val playback: Playback,
    private val sound: () -> Flow<Sound>,
    private val hasPermission: () -> Boolean,
    private val startService: () -> Unit,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableListening = MutableStateFlow<ListenUi?>(null)
    private val mutableLearning = MutableStateFlow<Learning?>(null)
    private val mutableIsMicOn = MutableStateFlow(false)
    private val isSideOver = MutableStateFlow(false)
    private var job: Job? = null

    /** Null, gdy nikt nie klikał „Słuchaj” albo płyta została rozpoznana i już gra. */
    val listening: StateFlow<ListenUi?> = mutableListening.asStateFlow()
    val learning: StateFlow<Learning?> = mutableLearning.asStateFlow()
    val isMicOn: StateFlow<Boolean> = mutableIsMicOn.asStateFlow()

    /** Wywoływać tylko z widocznego ekranu: z tła Android nie pozwala włączyć mikrofonu. */
    fun listen() {
        mutableLearning.value = null
        useMicrophone({ mutableListening.value = it?.let(ListenUi::Failed) ?: ListenUi.Waiting }) {
            // Mikrofon słyszałby Spotify i mógłby rozpoznać je zamiast płyty.
            silenceSpotify()
            val known = withContext(worker) { library.knownSides() }
            val recognizer = Recognizer(known.index)
            val (result, heardAtMs) = sound().map { recognizer.add(it.samples) to it.endedAtMs }.flowOn(worker)
                .first { (recognition, _) ->
                    when (recognition) {
                        Recognition.Waiting -> mutableListening.value = ListenUi.Waiting
                        Recognition.Listening -> mutableListening.value = ListenUi.Listening
                        else -> return@first true
                    }
                    false
                }
            when (result) {
                is Recognition.Found -> play(known.sides[result.sideId.toInt()], result.positionMs, heardAtMs)
                is Recognition.SideOnly -> mutableListening.value = sideOnly(known.sides[result.sideId.toInt()])
                Recognition.NothingHeard -> mutableListening.value = ListenUi.NothingHeard
                else -> mutableListening.value = ListenUi.Unknown
            }
        }
    }

    /** Wywoływać tylko z widocznego ekranu, jak [listen]. */
    fun learn(album: Album, side: Side) {
        fun show(state: LearnState) {
            mutableLearning.value = Learning(album, side, state)
        }
        mutableListening.value = null
        isSideOver.value = false
        useMicrophone({ show(it?.let(LearnState::Failed) ?: LearnState.Waiting) }) {
            silenceSpotify()
            val learner = SideLearner(side.tracks.map { it.durationMs })
            val (result, _) = sound().map { sound ->
                val result = learner.add(sound.samples) ?: if (isSideOver.value) learner.finish() else null
                result to learner.progress
            }.flowOn(worker).first { (result, progress) ->
                if (result == null && progress.heardMs > 0) {
                    // Do pełnych sekund, żeby nie odświeżać ekranu przy każdej porcji dźwięku.
                    show(LearnState.Learning(progress.heardMs / 1_000 * 1_000, progress.isSilent))
                }
                result != null
            }
            when (result) {
                is LearningResult.Learned -> {
                    val isSaved = library.saveLearned(album.id, side, result.side)
                    if (isSaved) show(LearnState.Learned) else mutableLearning.value = null
                }
                is LearningResult.Interrupted -> show(LearnState.Interrupted(result.heardMs))
                else -> show(LearnState.NothingHeard)
            }
        }
    }

    /** Rowek końcowy potrafi trzaskać tak, że nie wygląda na ciszę; wtedy koniec strony wskazuje użytkownik. */
    fun finishSide() {
        isSideOver.value = true
    }

    /** Wyłącza mikrofon i chowa wynik. */
    fun stop() {
        job?.cancel()
        mutableListening.value = null
        mutableLearning.value = null
    }

    /** [report] dostaje null przy starcie, a potem ewentualny kłopot z mikrofonem. */
    private fun useMicrophone(report: (MicProblem?) -> Unit, block: suspend () -> Unit) {
        val previous = job
        if (!hasPermission()) {
            previous?.cancel()
            report(MicProblem.DENIED)
            return
        }
        report(null)
        mutableIsMicOn.value = true
        startService()
        job = scope.launch {
            previous?.cancelAndJoin()
            try {
                block()
            } catch (_: MicBusy) {
                report(MicProblem.BUSY)
            } finally {
                // Zadanie zastąpione przez następne nie wyłącza mikrofonu, którego tamto już używa.
                if (job === coroutineContext.job) mutableIsMicOn.value = false
            }
        }
    }

    private suspend fun silenceSpotify() {
        playback.end()
        withTimeoutOrNull(SILENCE_LIMIT_MS) { playback.isBusy.first { !it } }
    }

    private suspend fun play(side: KnownSide, learnedMs: Long, heardAtMs: Long) {
        val record = find(side)
        val sideIndex = record?.sides?.indexOfFirst { it.letter == side.letter } ?: -1
        val starts = record?.learned?.get(side.letter)
        if (record == null || starts == null || sideIndex < 0) {
            mutableListening.value = ListenUi.Unknown
            return
        }
        val place = placeOnSide(learnedMs, starts, record.sides[sideIndex].tracks.map { it.durationMs })
        val request = PlayRequest(
            album = record.album,
            sides = record.sides,
            sideIndex = sideIndex,
            trackIndex = place.trackIndex,
            positionMs = place.positionMs,
            movingSinceMs = heardAtMs,
        )
        playback.play(request)
        mutableListening.value = null
    }

    private suspend fun sideOnly(side: KnownSide): ListenUi {
        val album = find(side)?.album ?: return ListenUi.Unknown
        return ListenUi.SideOnly(album.id, album.title, album.artist, album.coverUrl, side.letter)
    }

    private suspend fun find(side: KnownSide): Record? = library.records.first().find { it.album.id == side.albumId }

    private companion object {
        const val SILENCE_LIMIT_MS = 15_000L
    }
}
