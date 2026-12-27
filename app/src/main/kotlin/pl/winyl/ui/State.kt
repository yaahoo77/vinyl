package pl.winyl.ui

import pl.winyl.core.Album
import pl.winyl.core.AlbumSummary
import pl.winyl.core.Side
import pl.winyl.core.session.SidePlan

enum class Tab { START, COLLECTION, ADD }

sealed interface Problem {
    data object NoNetwork : Problem
    data object LoginRequired : Problem

    /** Użytkownik odmówił zgody na stronie Spotify. */
    data object LoginDenied : Problem
    data object LoginFailed : Problem
    data object PremiumRequired : Problem
    data object DeviceUnavailable : Problem
    data object SpotifyMissing : Problem
    data object RateLimited : Problem

    /** Wyczerpany limit konta deweloperskiego; ponawianie nie pomoże. */
    data object QuotaExceeded : Problem

    /** [details]: to, co odpowiedziało Spotify, żeby nieznany błąd dało się rozpoznać. */
    data class Other(val details: String?) : Problem
}

data class LoginUi(val isLoggedIn: Boolean, val isFinishing: Boolean = false, val problem: Problem? = null)

data class AlbumItem(
    val id: String,
    val title: String,
    val artist: String,
    val year: String?,
    val coverUrl: String?,
    val sideCount: Int,
    val playCount: Int,
    /** Litery stron, które aplikacja umie już rozpoznać, w kolejności alfabetycznej. */
    val learnedSides: List<Char>,
)

data class HistoryItem(
    val id: Long,
    val albumId: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val side: Char,
    val playedAtMs: Long,
)

/** Listy od najnowszych. [canListen]: jest co najmniej jedna nauczona strona, więc „Słuchaj” ma sens. */
data class StartUi(
    val login: LoginUi,
    val recent: List<AlbumItem>,
    val albums: List<AlbumItem>,
    val canListen: Boolean,
)

/** Albumy alfabetycznie według wykonawcy, historia od najnowszych. */
data class CollectionUi(val albums: List<AlbumItem>, val history: List<HistoryItem>)

/** [playingUri]: utwór z tej płyty, który właśnie gra. Null także na pauzie. [learnedSides]: litery stron. */
data class AlbumUi(
    val album: Album,
    val sides: List<Side>,
    val playCount: Int,
    val playingUri: String?,
    val learnedSides: Set<Char>,
)

data class SearchUi(val query: String, val state: SearchState)

sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState

    /** [owned]: identyfikatory albumów, które są już w kolekcji. */
    data class Results(val albums: List<AlbumSummary>, val owned: Set<String>) : SearchState
    data class Failed(val problem: Problem) : SearchState
}

sealed interface SidesUi {
    data object Loading : SidesUi
    data class Failed(val problem: Problem) : SidesUi

    /** [isNew]: płyta nie jest jeszcze w kolekcji. */
    data class Ready(val album: Album, val plan: SidePlan, val isNew: Boolean, val isSaving: Boolean = false) : SidesUi
}

enum class PlayerStatus(val isOver: Boolean = false) {
    /** Telefonu nie ma na liście urządzeń, więc aplikacja otworzyła Spotify i czeka. */
    OPENING_SPOTIFY,
    STARTING,
    PLAYING,
    PAUSED,
    SIDE_FINISHED(isOver = true),

    /** Użytkownik przejął sterowanie w Spotify. */
    STOPPED_IN_SPOTIFY(isOver = true),
    OTHER_MUSIC(isOver = true),
    SEEKED(isOver = true),
    OTHER_DEVICE(isOver = true),

    /** Spotify przyjęło polecenie, ale nie zaczęło grać. */
    NOT_STARTED(isOver = true),

    /** Granie przerwał brak logowania, a konto jest już z powrotem połączone. */
    RECONNECTED(isOver = true),

    /** Przyczyna jest w [PlayerUi.problem]. */
    FAILED(isOver = true),
}

/** Co wie mikrofon, który po rozpoznaniu płyty słucha jej dalej. */
enum class FollowUi {
    /** Spotify gra równo z płytą. */
    TOGETHER,

    /** Spotify na chwilę milczy, żeby było słychać, czy płyta jeszcze gra. */
    CHECKING,

    /** Płyta milczy. */
    WAITING,
    RECOGNIZING,

    /** Strona jest znana, ale miejsce na niej nie. */
    PLACE_UNKNOWN,
    RECORD_UNKNOWN,

    /** Użytkownik wstrzymał muzykę albo Spotify nie działa; mikrofon niczego nie puszcza. */
    HELD,

    /** Mikrofon zabrała inna aplikacja, np. rozmowa. */
    MIC_BUSY,
}

data class PlayerUi(
    val trackTitle: String,
    val artist: String,
    val albumTitle: String,
    val coverUrl: String?,
    val side: Char,
    val trackNumber: Int,
    val trackCount: Int,
    val positionMs: Long,
    val durationMs: Long,
    val status: PlayerStatus,

    /** Przy [PlayerStatus.PLAYING] i [PlayerStatus.PAUSED] to chwilowy kłopot, np. brak sieci. */
    val problem: Problem? = null,
    val nextSide: Char? = null,

    /** Null: mikrofon jest wyłączony, a stronę wybrano ręcznie. */
    val follow: FollowUi? = null,

    /** Strona wybrana ręcznie jest nauczona, więc mikrofon może ustalić miejsce na niej. */
    val canListen: Boolean = false,
) {
    /** Bez pomocy użytkownika Spotify nie ruszy, przynajmniej na razie. */
    val isStoppedByProblem: Boolean
        get() = status.isOver && status != PlayerStatus.SIDE_FINISHED && (follow == null || follow == FollowUi.HELD)

    /** Gdy muzyką steruje mikrofon, a nie ma czego wstrzymać, przycisk pauzy byłby martwy. */
    val canPause: Boolean
        get() = (status == PlayerStatus.PLAYING || status == PlayerStatus.PAUSED) &&
            (follow == null || follow == FollowUi.TOGETHER || follow == FollowUi.HELD)
    val needsLogin: Boolean get() = status == PlayerStatus.FAILED && problem == Problem.LoginRequired
}

data class DeviceItem(val id: String, val name: String)

enum class MicProblem {
    /** Brak zgody na mikrofon. */
    DENIED,

    /** Mikrofonu używa inna aplikacja, np. trwa rozmowa. */
    BUSY,
}

/** Rozpoznawanie płyty po „Słuchaj”. Po rozpoznaniu otwiera się odtwarzacz, więc nie ma tu stanu sukcesu. */
sealed interface ListenUi {
    /** Zatrzymuje Spotify i szuka urządzenia; mikrofon jeszcze nie słucha. */
    data object Preparing : ListenUi

    /** Mikrofon działa, ale nie słychać jeszcze muzyki. */
    data object Waiting : ListenUi
    data object Listening : ListenUi
    data object Unknown : ListenUi
    data object NothingHeard : ListenUi

    /** Płyta i strona są pewne, ale miejsce nie. */
    data class SideOnly(
        val albumId: String,
        val title: String,
        val artist: String,
        val coverUrl: String?,
        val side: Char,
    ) : ListenUi
    data class Failed(val problem: MicProblem) : ListenUi

    /** Rozpoznanej płyty nie byłoby na czym puścić. */
    data class SpotifyFailed(val problem: Problem) : ListenUi
}

/** [nextSide]: następna strona tej płyty, której jeszcze nie nauczono. */
data class LearnUi(
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val side: Char,
    val expectedMs: Long,
    val state: LearnState,
    val nextSide: Char?,
)

sealed interface LearnState {
    /** Instrukcja przed włączeniem mikrofonu. */
    data object Ready : LearnState

    /** Zatrzymuje Spotify; mikrofon jeszcze nie słucha. */
    data object Preparing : LearnState

    /** Mikrofon działa, czeka na muzykę. */
    data object Waiting : LearnState
    data class Learning(val heardMs: Long, val isSilent: Boolean) : LearnState
    data object Learned : LearnState

    /** Muzyka urwała się za wcześnie; nic nie zapisano. */
    data class Interrupted(val heardMs: Long) : LearnState
    data object NothingHeard : LearnState
    data class Failed(val problem: MicProblem) : LearnState
}

/** Ręczna poprawka początków utworów na nauczonej stronie. */
data class BoundariesUi(val title: String, val side: Char, val tracks: List<BoundaryItem>)

/** Początek można przesuwać tylko w granicach [minMs]..[maxMs], żeby utwory się nie zamieniły. */
data class BoundaryItem(val title: String, val startMs: Long, val minMs: Long, val maxMs: Long)

sealed interface BackupUi {
    data object Idle : BackupUi
    data object Working : BackupUi
    data class Exported(val albumCount: Int) : BackupUi
    data class Imported(val albumCount: Int) : BackupUi

    /** Nie udało się zapisać albo odczytać pliku, np. brak miejsca. */
    data object FileFailed : BackupUi

    /** To nie jest kopia kolekcji albo plik jest uszkodzony. Kolekcja się nie zmieniła. */
    data object Damaged : BackupUi
}

data class SettingsUi(
    val login: LoginUi,
    /** Null: ten telefon. */
    val selectedDevice: DeviceItem?,
    /** Inne urządzenia Spotify Connect, bez tego telefonu. */
    val otherDevices: List<DeviceItem>,
    val isLoadingDevices: Boolean,
    val devicesProblem: Problem?,
    /** Dlaczego Spotify na tym telefonie nie dało się obudzić w tle. */
    val wakeProblem: String?,
    val volumePercent: Int,
    val backup: BackupUi,
)
