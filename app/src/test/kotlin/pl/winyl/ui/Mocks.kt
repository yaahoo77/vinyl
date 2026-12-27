package pl.winyl.ui

import android.content.Context
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.annotation.ExperimentalCoilApi
import coil3.test.FakeImageLoaderEngine
import java.time.LocalTime
import java.time.ZonedDateTime
import pl.winyl.core.Album
import pl.winyl.core.AlbumSummary
import pl.winyl.core.Track
import pl.winyl.core.session.SidePlan

/** Wszyscy wykonawcy, albumy i utwory są zmyśleni. */
internal object Mocks {
    private const val COVERS = "https://okladki.test/"

    private val coverColors = mapOf(
        "semafor" to 0xFF5B6B73.toInt(),
        "koncerty" to 0xFF7A5C4E.toInt(),
        "ogrod" to 0xFF5F6E52.toInt(),
        "latarnie" to 0xFF4F5478.toInt(),
        "mgla" to 0xFF806B57.toInt(),
        "piwnica" to 0xFF6B4A5A.toInt(),
    )

    val album = Album(
        id = "semafor",
        uri = "spotify:album:semafor",
        title = "Semafor",
        artist = "Trio Haliny Brzozowskiej",
        year = "1978",
        coverUrl = COVERS + "semafor",
        tracks = tracks(
            "Peron czwarty" to 266,
            "Zaspany konduktor" to 221,
            "Kawa z termosu" to 178,
            "Bocznica" to 364,
            "Szron na szybie" to 287,
            "Ostatni wagon" to 312,
            "Dom przy torach" to 441,
            "Semafor" to 199,
            "Rozkład niedzielny" to 253,
        ),
    )

    val longAlbum = Album(
        id = "koncerty",
        uri = "spotify:album:koncerty",
        title = "Koncerty w dawnej hali dworca towarowego, nagrania z lat 1971-1974",
        artist = "Orkiestra Taneczna Domu Kultury Kolejarza w Zawadach Górnych",
        year = "1975",
        coverUrl = COVERS + "koncerty",
        tracks = tracks(
            "Uwertura na dwa akordeony, trąbkę i zepsuty zegar dworcowy" to 611,
            "Walc zawiadowcy" to 402,
            "Oczekiwanie na pociąg opóźniony o czterdzieści minut (wersja pełna)" to 958,
            "Polka towarowa" to 233,
            "Kołysanka dla dyżurnego ruchu" to 377,
            "Marsz bagażowych" to 291,
        ),
    )

    val plan = SidePlan.propose(album.tracks)

    /** Strona A ma ponad 30 minut. */
    val longSidePlan = SidePlan(longAlbum.tracks, listOf('A', 'A', 'A', 'B', 'B', 'B'))

    val albumUi = AlbumUi(album, plan.sides, playCount = 5, playingUri = null, learnedSides = setOf('A'))

    val albums = listOf(
        AlbumItem("ogrod", "Ogród na dachu", "Kwartet Latarników", "1983", COVERS + "ogrod", 2, 1, listOf('A', 'B')),
        AlbumItem("latarnie", "Latarnie", "Kwartet Latarników", "1986", COVERS + "latarnie", 4, 0, listOf('A', 'C')),
        AlbumItem("mgla", "Mgła nad stawem", "Mirosz Zagajny", null, null, 2, 12, emptyList()),
        AlbumItem("koncerty", longAlbum.title, longAlbum.artist, "1975", COVERS + "koncerty", 2, 22, listOf('B')),
        AlbumItem("semafor", album.title, album.artist, "1978", COVERS + "semafor", 2, 5, listOf('A')),
        AlbumItem("piwnica", "Piwnica", "Zespół Nocny Skład", "1991", COVERS + "piwnica", 1, 3, emptyList()),
    )

    val history: List<HistoryItem>
        get() {
            val now = ZonedDateTime.now()
            return listOf(
                historyItem(1, albums[4], 'B', now.with(LocalTime.of(20, 15))),
                historyItem(2, albums[4], 'A', now.with(LocalTime.of(19, 50))),
                historyItem(3, albums[3], 'A', now.minusDays(1).with(LocalTime.of(21, 3))),
                historyItem(4, albums[2], 'A', now.minusDays(20).with(LocalTime.of(18, 40))),
                historyItem(5, albums[5], 'A', now.minusYears(1).with(LocalTime.of(9, 5))),
            )
        }

    val searchResults = SearchState.Results(
        albums = listOf(
            AlbumSummary("semafor", album.title, album.artist, "1978", COVERS + "semafor", 9),
            AlbumSummary("koncerty", longAlbum.title, longAlbum.artist, "1975", COVERS + "koncerty", 6),
            AlbumSummary("mgla", "Mgła nad stawem", "Mirosz Zagajny", null, null, 1),
            AlbumSummary("latarnie", "Latarnie", "Kwartet Latarników", "1986", COVERS + "latarnie", 22),
        ),
        owned = setOf("semafor"),
    )

    val player = PlayerUi(
        trackTitle = "Zaspany konduktor",
        artist = album.artist,
        albumTitle = album.title,
        coverUrl = album.coverUrl,
        side = 'A',
        trackNumber = 2,
        trackCount = 5,
        positionMs = 77_000,
        durationMs = 221_000,
        status = PlayerStatus.PLAYING,
    )

    val sideOnly = ListenUi.SideOnly(album.id, album.title, album.artist, album.coverUrl, side = 'B')

    val learn = LearnUi(
        title = album.title,
        artist = album.artist,
        coverUrl = album.coverUrl,
        side = 'A',
        expectedMs = plan.sides[0].durationMs,
        state = LearnState.Ready,
        nextSide = 'B',
    )

    /** Pierwszy utwór nie może zacząć się wcześniej, a trzeci stoi 3 s od dolnej granicy. */
    val boundaries = BoundariesUi(
        title = album.title,
        side = 'A',
        tracks = listOf(
            BoundaryItem("Peron czwarty", startMs = 0, minMs = 0, maxMs = 267_000),
            BoundaryItem("Zaspany konduktor", startMs = 268_000, minMs = 1_000, maxMs = 489_000),
            BoundaryItem("Kawa z termosu", startMs = 490_000, minMs = 487_000, maxMs = 668_000),
            BoundaryItem("Bocznica", startMs = 669_000, minMs = 491_000, maxMs = 1_034_000),
            BoundaryItem("Szron na szybie", startMs = 1_035_000, minMs = 670_000, maxMs = 1_321_000),
        ),
    )

    val settings = SettingsUi(
        login = LoginUi(isLoggedIn = true),
        selectedDevice = null,
        otherDevices = listOf(DeviceItem("salon", "Głośnik w salonie"), DeviceItem("biurko", "Komputer przy biurku")),
        isLoadingDevices = false,
        devicesProblem = null,
        wakeProblem = null,
        volumePercent = 30,
        backup = BackupUi.Idle,
    )

    /** Jednolite kolory zamiast okładek, żeby testy nie potrzebowały sieci. */
    @OptIn(ExperimentalCoilApi::class, DelicateCoilApi::class)
    fun installCovers(context: Context) {
        val engine = FakeImageLoaderEngine.Builder()
        coverColors.forEach { (id, color) -> engine.intercept(COVERS + id, ColorImage(color)) }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components { add(engine.build()) }.build())
    }

    private fun tracks(vararg titlesAndSeconds: Pair<String, Int>) =
        titlesAndSeconds.map { (title, seconds) -> Track("spotify:track:$title", title, seconds * 1_000L) }

    private fun historyItem(id: Long, album: AlbumItem, side: Char, playedAt: ZonedDateTime) =
        HistoryItem(id, album.id, album.title, album.artist, album.coverUrl, side, playedAt.toInstant().toEpochMilli())
}
