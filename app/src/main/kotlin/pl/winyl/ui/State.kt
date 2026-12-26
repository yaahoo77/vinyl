package pl.winyl.ui

import pl.winyl.core.Album
import pl.winyl.core.AlbumSummary
import pl.winyl.core.Side
import pl.winyl.core.session.SidePlan

enum class Tab { START, COLLECTION, ADD }

enum class Problem {
    NO_NETWORK,
    LOGIN_REQUIRED,

    /** Użytkownik odmówił zgody na stronie Spotify. */
    LOGIN_DENIED,
    LOGIN_FAILED,
    PREMIUM_REQUIRED,
    DEVICE_UNAVAILABLE,
    SPOTIFY_MISSING,
    RATE_LIMITED,

    /** Wyczerpany limit konta deweloperskiego; ponawianie nie pomoże. */
    QUOTA_EXCEEDED,
    OTHER,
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

/** Listy od najnowszych. */
data class StartUi(val login: LoginUi, val recent: List<AlbumItem>, val albums: List<AlbumItem>)

/** Albumy alfabetycznie według wykonawcy, historia od najnowszych. */
data class CollectionUi(val albums: List<AlbumItem>, val history: List<HistoryItem>)

data class AlbumUi(val album: Album, val sides: List<Side>, val playCount: Int, val playing: PlayingTrack?)

/** Bieżące miejsce na tej płycie. [isPlaying] jest false na pauzie i przed startem. */
data class PlayingTrack(val sideIndex: Int, val trackIndex: Int, val isPlaying: Boolean)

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

    /** Przyczyna jest w [PlayerUi.problem]. */
    FAILED(isOver = true),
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
)

data class DeviceItem(val id: String, val name: String)

data class SettingsUi(
    val login: LoginUi,
    /** Null: ten telefon. */
    val selectedDevice: DeviceItem?,
    /** Inne urządzenia Spotify Connect, bez tego telefonu. */
    val otherDevices: List<DeviceItem>,
    val isLoadingDevices: Boolean,
    val devicesProblem: Problem?,
    val volumePercent: Int,
)
