package pl.winyl.core

data class AlbumSummary(
    val id: String,
    val title: String,
    val artist: String,
    val year: String?,
    val coverUrl: String?,
    val trackCount: Int,
)

data class Album(
    val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val year: String?,
    val coverUrl: String?,
    val tracks: List<Track>,
)

data class Track(
    val uri: String,
    val title: String,
    val durationMs: Long,
)

/** Jedna strona płyty. Utwory są w kolejności odtwarzania. */
data class Side(
    val letter: Char,
    val tracks: List<Track>,
) {
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
}
