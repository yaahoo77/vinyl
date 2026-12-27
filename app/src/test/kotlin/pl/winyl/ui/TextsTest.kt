package pl.winyl.ui

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextsTest {
    @Test
    fun `liczebniki odmieniają się po polsku`() {
        val expected = mapOf(
            0 to "0 odsłuchów",
            1 to "1 odsłuch",
            2 to "2 odsłuchy",
            4 to "4 odsłuchy",
            5 to "5 odsłuchów",
            12 to "12 odsłuchów",
            14 to "14 odsłuchów",
            21 to "21 odsłuchów",
            22 to "22 odsłuchy",
            112 to "112 odsłuchów",
            122 to "122 odsłuchy",
        )
        assertEquals(expected, expected.keys.associateWith(::playsText))
        assertEquals(listOf("1 strona", "2 strony", "6 stron"), listOf(1, 2, 6).map(::sidesText))
        assertEquals(listOf("1 utwór", "3 utwory", "11 utworów"), listOf(1, 3, 11).map(::tracksText))
        assertEquals(listOf("1 płyta", "4 płyty", "10 płyt"), listOf(1, 4, 10).map(::albumsText))
    }

    @Test
    fun `stan nauki płyty wymienia strony tylko przy częściowej nauce`() {
        fun text(sideCount: Int, vararg learned: Char) =
            learnedText(Mocks.albums[0].copy(sideCount = sideCount, learnedSides = learned.toList()))

        assertEquals("Bez nauki", text(2))
        assertEquals("Nauczona strona: B", text(2, 'B'))
        assertEquals("Nauczone strony: A, C", text(4, 'A', 'C'))
        assertEquals("Nauczona", text(2, 'A', 'B'))
        assertEquals("Nauczona", text(1, 'A'))
    }

    @Test
    fun `wynik kopii odmienia liczbę płyt`() {
        assertNull(backupText(BackupUi.Idle))
        assertEquals("Zapisano 1 płytę.", backupText(BackupUi.Exported(1)))
        assertEquals("Zapisano 5 płyt.", backupText(BackupUi.Exported(5)))
        assertEquals("Wczytano 3 płyty.", backupText(BackupUi.Imported(3)))
    }

    @Test
    fun `długość nauki jest w pełnych minutach`() {
        assertEquals("ok. 1 min", aboutMinutesText(10_000))
        assertEquals("ok. 21 min", aboutMinutesText(21 * 60_000L + 29_000))
        assertEquals("ok. 22 min", aboutMinutesText(21 * 60_000L + 30_000))
    }

    @Test
    fun `czas ma godziny tylko powyżej godziny`() {
        assertEquals("0:00", timeText(999))
        assertEquals("3:05", timeText(185_000))
        assertEquals("59:59", timeText(3_599_000))
        assertEquals("1:02:05", timeText(3_725_000))
        assertEquals("0:00", timeText(-999))
        assertEquals("-0:20", timeText(-20_000))
    }

    @Test
    fun `data odsłuchu jest liczona według dnia, a nie doby`() {
        val zone = ZoneId.of("Europe/Warsaw")
        val now = ZonedDateTime.of(2026, 1, 2, 0, 30, 0, 0, zone)
        fun text(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
            playedAtText(ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli(), now)

        assertEquals("Dzisiaj, 0:05", text(2026, 1, 2, 0, 5))
        assertEquals("Wczoraj, 0:10", text(2026, 1, 1, 0, 10))
        assertEquals("24 grudnia 2025, 18:40", text(2025, 12, 24, 18, 40))
        assertEquals("1 lutego, 21:03", playedAtText(
            playedAtMs = ZonedDateTime.of(2026, 2, 1, 21, 3, 0, 0, zone).toInstant().toEpochMilli(),
            now = now.withMonth(6),
        ))
    }

    @Test
    fun `każdy stan i każdy problem ma własny tekst`() {
        val problems = listOf(
            Problem.NoNetwork, Problem.LoginRequired, Problem.LoginDenied, Problem.LoginFailed, Problem.PremiumRequired,
            Problem.DeviceUnavailable, Problem.SpotifyMissing, Problem.RateLimited, Problem.QuotaExceeded,
            Problem.Other(null), Problem.Other("HTTP 403"),
        ).map(::problemText)
        assertEquals(problems.size, problems.toSet().size)

        val player = Mocks.player.copy(problem = Problem.NoNetwork)
        val statuses = PlayerStatus.entries.map { statusText(player.copy(status = it)) }
        assertEquals(statuses.size, statuses.toSet().size)
        assertTrue(problemText(Problem.NoNetwork) in statuses)

        val follows = FollowUi.entries.map { statusText(player.copy(status = PlayerStatus.PAUSED, follow = it)) }
        assertEquals(follows.size - 1, follows.toSet().size)
        assertEquals("na pauzie obie sytuacje wyglądają tak samo", statusText(player.copy(status = PlayerStatus.PAUSED)),
            statusText(player.copy(status = PlayerStatus.PAUSED, follow = FollowUi.HELD)))
    }

    @Test
    fun `kłopot ze Spotify widać, dopóki aplikacja nie spróbuje ponownie`() {
        val failed = Mocks.player.copy(status = PlayerStatus.FAILED, problem = Problem.NoNetwork)
        assertEquals(problemText(Problem.NoNetwork), statusText(failed.copy(follow = FollowUi.HELD)))
        assertEquals("Rozpoznaję płytę.", statusText(failed.copy(follow = FollowUi.RECOGNIZING)))
    }
}
