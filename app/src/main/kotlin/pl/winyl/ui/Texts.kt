package pl.winyl.ui

import java.time.Instant
import java.time.ZonedDateTime

fun problemText(problem: Problem): String = when (problem) {
    Problem.NoNetwork -> "Brak połączenia z internetem."
    Problem.LoginRequired -> "Konto Spotify nie jest połączone."
    Problem.LoginDenied -> "Odmówiono zgody na stronie Spotify."
    Problem.LoginFailed -> "Logowanie nie powiodło się."
    Problem.PremiumRequired -> "Sterowanie odtwarzaniem wymaga Spotify Premium."
    Problem.DeviceUnavailable -> "Spotify nie widzi wybranego urządzenia."
    Problem.SpotifyMissing -> "Na telefonie nie ma aplikacji Spotify."
    Problem.RateLimited -> "Za dużo zapytań do Spotify. Odczekaj chwilę."
    Problem.QuotaExceeded -> "Wyczerpany limit zapytań do Spotify. Spróbuj później."
    is Problem.Other -> if (problem.details == null) "Spotify zwróciło błąd." else "Spotify zwróciło błąd (${problem.details})."
}

internal fun statusText(ui: PlayerUi): String = when (ui.follow.takeUnless { ui.isStoppedByProblem }) {
    null, FollowUi.HELD -> playbackText(ui)
    FollowUi.TOGETHER -> if (ui.status == PlayerStatus.PLAYING) "Gra równo z płytą" else playbackText(ui)
    FollowUi.CHECKING -> "Sprawdzam, czy płyta jeszcze gra."
    FollowUi.WAITING ->
        if (ui.status == PlayerStatus.SIDE_FINISHED) "Koniec strony ${ui.side}. Czekam na następną."
        else "Płyta milczy. Czekam, aż znów zagra."
    FollowUi.RECOGNIZING -> "Rozpoznaję płytę."
    FollowUi.PLACE_UNKNOWN -> "Znam tę płytę, ale nie wiem, które to miejsce. Słucham dalej."
    FollowUi.RECORD_UNKNOWN -> "Teraz gra płyta, której nie znam."
    FollowUi.MIC_BUSY -> "Mikrofonu używa inna aplikacja. Czekam, aż się zwolni."
}

private fun playbackText(ui: PlayerUi): String = when (ui.status) {
    PlayerStatus.OPENING_SPOTIFY -> "Otwieram Spotify. Wróć tu, gdy się włączy."
    PlayerStatus.STARTING -> "Włączam stronę ${ui.side}."
    PlayerStatus.PLAYING -> "Gra"
    PlayerStatus.PAUSED -> "Pauza"
    PlayerStatus.SIDE_FINISHED -> "Koniec strony ${ui.side}."
    PlayerStatus.STOPPED_IN_SPOTIFY -> "Zatrzymano w Spotify. Oddaję sterowanie."
    PlayerStatus.OTHER_MUSIC -> "W Spotify gra inna muzyka. Oddaję sterowanie."
    PlayerStatus.SEEKED -> "Przewinięto w Spotify. Oddaję sterowanie."
    PlayerStatus.OTHER_DEVICE -> "Spotify gra na innym urządzeniu. Oddaję sterowanie."
    PlayerStatus.NOT_STARTED -> "Spotify nie zaczęło grać."
    PlayerStatus.RECONNECTED -> "Konto Spotify jest już połączone."
    PlayerStatus.FAILED -> problemText(ui.problem ?: Problem.Other(null))
}

/** Null, gdy nie ma o czym mówić. */
internal fun backupText(backup: BackupUi): String? = when (backup) {
    BackupUi.Idle -> null
    BackupUi.Working -> "Przetwarzam plik."
    is BackupUi.Exported -> "Zapisano ${savedAlbumsText(backup.albumCount)}."
    is BackupUi.Imported -> "Wczytano ${savedAlbumsText(backup.albumCount)}."
    BackupUi.FileFailed -> "Nie udało się zapisać albo odczytać pliku."
    BackupUi.Damaged -> "To nie jest kopia kolekcji albo plik jest uszkodzony. Kolekcja się nie zmieniła."
}

internal fun learnedText(album: AlbumItem): String {
    val learned = album.learnedSides
    return when {
        learned.isEmpty() -> "Bez nauki"
        learned.size >= album.sideCount -> "Nauczona"
        learned.size == 1 -> "Nauczona strona: ${learned.single()}"
        else -> "Nauczone strony: ${learned.joinToString(", ")}"
    }
}

internal fun playsText(count: Int) = counted(count, "odsłuch", "odsłuchy", "odsłuchów")

internal fun sidesText(count: Int) = counted(count, "strona", "strony", "stron")

internal fun tracksText(count: Int) = counted(count, "utwór", "utwory", "utworów")

internal fun albumsText(count: Int) = counted(count, "płyta", "płyty", "płyt")

private fun savedAlbumsText(count: Int) = counted(count, "płytę", "płyty", "płyt")

private fun counted(count: Int, one: String, few: String, many: String): String {
    val noun = when {
        count == 1 -> one
        count % 10 in 2..4 && count % 100 !in 12..14 -> few
        else -> many
    }
    return "$count $noun"
}

/** 3:05 albo 1:02:05. */
internal fun timeText(ms: Long): String {
    if (ms <= -1000) return "-" + timeText(-ms)
    val seconds = ms / 1000
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val tail = twoDigits(seconds % 60)
    return if (hours > 0) "$hours:${twoDigits(minutes)}:$tail" else "$minutes:$tail"
}

/** Zaokrągla do pełnych minut. */
internal fun aboutMinutesText(ms: Long) = "ok. ${((ms + 30_000) / 60_000).coerceAtLeast(1)} min"

internal fun playedAtText(playedAtMs: Long, now: ZonedDateTime = ZonedDateTime.now()): String {
    val playedAt = Instant.ofEpochMilli(playedAtMs).atZone(now.zone)
    val today = now.toLocalDate()
    val date = playedAt.toLocalDate()
    val dayAndMonth = "${date.dayOfMonth} ${MONTHS[date.monthValue - 1]}"
    val day = when {
        date == today -> "Dzisiaj"
        date == today.minusDays(1) -> "Wczoraj"
        date.year == today.year -> dayAndMonth
        else -> "$dayAndMonth ${date.year}"
    }
    return "$day, ${playedAt.hour}:${twoDigits(playedAt.minute.toLong())}"
}

private fun twoDigits(value: Long) = value.toString().padStart(2, '0')

private val MONTHS = listOf(
    "stycznia", "lutego", "marca", "kwietnia", "maja", "czerwca",
    "lipca", "sierpnia", "września", "października", "listopada", "grudnia",
)
