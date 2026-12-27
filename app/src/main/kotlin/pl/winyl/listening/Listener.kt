package pl.winyl.listening

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.listening.LearningResult
import pl.winyl.core.listening.SideLearner
import pl.winyl.data.Library
import pl.winyl.playback.Playback
import pl.winyl.ui.FollowUi
import pl.winyl.ui.LearnState
import pl.winyl.ui.ListenUi
import pl.winyl.ui.MicProblem

/** Nauka jednej strony, trwająca albo zakończona. */
data class Learning(val album: Album, val side: Side, val state: LearnState)

/**
 * Wszystko, co używa mikrofonu: słuchanie płyty i nauka. Naraz działa najwyżej jedno. Stan zmienia się tylko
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
    private val nowMs: () -> Long,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableListening = MutableStateFlow<ListenUi?>(null)
    private val mutableFollowing = MutableStateFlow<FollowUi?>(null)
    private val mutableLearning = MutableStateFlow<Learning?>(null)
    private val mutableIsMicOn = MutableStateFlow(false)
    private val isSideOver = MutableStateFlow(false)
    private var watch: RecordWatch? = null
    private var job: Job? = null

    /** Null, gdy nikt nie klikał „Słuchaj” albo płyta została już rozpoznana. */
    val listening: StateFlow<ListenUi?> = mutableListening.asStateFlow()

    /** Od pierwszego rozpoznania do końca słuchania; poza tym null. */
    val following: StateFlow<FollowUi?> = mutableFollowing.asStateFlow()
    val learning: StateFlow<Learning?> = mutableLearning.asStateFlow()
    val isMicOn: StateFlow<Boolean> = mutableIsMicOn.asStateFlow()
    val isLearning: Boolean get() = isMicOn.value && learning.value != null

    /** Wywoływać tylko z widocznego ekranu: z tła Android nie pozwala włączyć mikrofonu. */
    fun listen() {
        mutableLearning.value = null
        mutableFollowing.value = null
        useMicrophone({ mutableListening.value = it?.let(ListenUi::Failed) ?: ListenUi.Preparing }) {
            playback.prepareDevice()?.let {
                mutableListening.value = ListenUi.SpotifyFailed(it)
                return@useMicrophone
            }
            playback.silence()
            val known = withContext(worker) { library.knownSides() }
            mutableListening.value = ListenUi.Waiting
            val watch = RecordWatch(library, playback, known, worker, nowMs) { listening, following ->
                mutableListening.value = listening
                mutableFollowing.value = following
            }
            this.watch = watch
            watch.run(sound)
            mutableFollowing.value = null
        }
    }

    /** Ustala miejsce płyty od nowa, bo użytkownik słyszy, że Spotify się z nią nie zgadza. */
    fun sync() {
        watch?.sync()
    }

    /** Wywoływać tylko z widocznego ekranu, jak [listen]. */
    fun learn(album: Album, side: Side) {
        fun show(state: LearnState) {
            mutableLearning.value = Learning(album, side, state)
        }
        mutableListening.value = null
        mutableFollowing.value = null
        isSideOver.value = false
        useMicrophone({ show(it?.let(LearnState::Failed) ?: LearnState.Preparing) }) {
            playback.silence()
            show(LearnState.Waiting)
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
        watch = null
        mutableListening.value = null
        mutableFollowing.value = null
        mutableLearning.value = null
    }

    /** [report] dostaje null przy starcie, a potem ewentualny kłopot z mikrofonem. */
    private fun useMicrophone(report: (MicProblem?) -> Unit, block: suspend () -> Unit) {
        val previous = job
        previous?.cancel()
        if (!hasPermission()) {
            report(MicProblem.DENIED)
            return
        }
        report(null)
        mutableIsMicOn.value = true
        startService()
        val started = scope.launch {
            // Naraz może działać tylko jeden AudioRecord.
            previous?.join()
            try {
                block()
            } catch (_: MicBusy) {
                report(MicProblem.BUSY)
            }
        }
        job = started
        // Także po anulowaniu przed startem. Zadanie już zastąpione nie gasi mikrofonu, którego używa następne.
        started.invokeOnCompletion { if (job === started) mutableIsMicOn.value = false }
    }
}
