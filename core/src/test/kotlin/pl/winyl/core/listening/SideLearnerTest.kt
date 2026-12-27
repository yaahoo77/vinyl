package pl.winyl.core.listening

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.cut
import pl.winyl.core.audio.withNoise
import pl.winyl.core.session.TrackPosition

class SideLearnerTest {
    private class Lesson(val result: LearningResult?, val seconds: Double, val progress: List<LearningProgress>) {
        val side get() = (result as LearningResult.Learned).side
    }

    private fun learn(audio: FloatArray, chunk: Int = CHUNK): Lesson {
        val learner = SideLearner(vinyl.durationsMs)
        val progress = mutableListOf<LearningProgress>()
        var samples = 0
        for (part in audio.chunks(chunk)) {
            samples += part.size
            val result = learner.add(part)
            progress += learner.progress
            if (result != null) return Lesson(result, samples.toDouble() / SAMPLE_RATE, progress)
        }
        return Lesson(null, samples.toDouble() / SAMPLE_RATE, progress)
    }

    private fun assertStarts(musicFrom: Double, side: LearnedSide) {
        assertEquals(vinyl.starts.size, side.trackStartsMs.size)
        for ((expected, actual) in vinyl.starts zip side.trackStartsMs) {
            assertEquals("${side.trackStartsMs}", musicFrom + expected, actual / 1000.0, 0.7)
        }
    }

    @Test
    fun `cala strona konczy sie sama po ciszy w rowku koncowym`() {
        val lesson = learn((needleDrop(LEAD_IN) + played + runOut(30.0)).withNoise(20.0, 2))
        assertStarts(LEAD_IN, lesson.side)
        assertEquals(LEAD_IN + vinyl.seconds + 15, lesson.seconds, 2.0)
        assertEquals("rowek początkowy to jedna przerwa", LEAD_IN, lesson.side.gaps.first().endMs / 1000.0, 0.7)
        assertEquals(0, lesson.side.gaps.first().startMs)
        assertEquals("początek, dwie przerwy i koniec: ${lesson.side.gaps}", 4, lesson.side.gaps.size)
    }

    @Test
    fun `postep liczy sie od muzyki, a nie od stuku igly`() {
        val lesson = learn(needleDrop(LEAD_IN) + played)
        assertNull(lesson.result)
        fun progressAt(second: Double) = lesson.progress[(second * SAMPLE_RATE / CHUNK).toInt()]
        assertEquals(LearningProgress(0, isSilent = true), progressAt(LEAD_IN - 1))
        assertEquals(30_000.0, progressAt(LEAD_IN + 30).heardMs.toDouble(), 700.0)
        // Detektor zauważa koniec i początek muzyki z opóźnieniem 1-2 s.
        val pause = progressAt(LEAD_IN + vinyl.starts[1] + 0.4)
        assertTrue(pause.isSilent)
        assertEquals(vinyl.durationsMs[0].toDouble(), pause.heardMs.toDouble(), 700.0)
        val nextTrack = progressAt(LEAD_IN + vinyl.starts[1] + 3)
        assertEquals((vinyl.starts[1] + 3) * 1000, nextTrack.heardMs.toDouble(), 700.0)
    }

    @Test
    fun `wielkosc porcji nie zmienia wyniku`() {
        val audio = needleDrop(LEAD_IN) + played + runOut(20.0)
        val small = learn(audio, 777).side
        val whole = learn(audio, audio.size).side
        assertEquals(small.trackStartsMs, whole.trackStartsMs)
        // Koniec ciszy jest sprawdzany co porcję, więc szum na końcu może się różnić, a muzyka nie.
        val end = ((LEAD_IN + vinyl.seconds) * SAMPLE_RATE / 512).toInt()
        assertArrayEquals(small.frames(end), whole.frames(end))
    }

    private fun LearnedSide.frames(end: Int) = fingerprint.frames.filter { it < end }.toIntArray()

    @Test
    fun `muzyka grajaca juz w chwili wlaczenia zaczyna strone od zera`() {
        assertStarts(0.0, learn(played + runOut(20.0)).side)
    }

    @Test
    fun `igla opuszczona drugi raz zaczyna strone od nowa`() {
        val again = needleDrop(LEAD_IN) + played.cut(0.0, 12.0) + surface(20.0, 6) + played + runOut(20.0)
        assertStarts(LEAD_IN + 12 + 20, learn(again).side)
    }

    @Test
    fun `rowek koncowy, ktory gra w kolko, nie przedluza nauki bez konca`() {
        val turn = vinyl.music.cut(20.0, 1.8)
        val locked = generateSequence { turn }.take(80).toList().toTypedArray().let { turns ->
            FloatArray(turns.size * turn.size) { turns[it / turn.size][it % turn.size] }
        }
        val lesson = learn(played + locked)
        assertStarts(0.0, lesson.side)
        assertEquals(vinyl.durationsMs.sum() / 1000 * 1.1 + 60, lesson.seconds, 1.0)
    }

    @Test
    fun `podniesiona igla przerywa nauke dopiero po minucie ciszy`() {
        val half = needleDrop(LEAD_IN) + played.cut(0.0, 60.0)
        val lesson = learn(half + surface(80.0, 7))
        assertEquals(60_000.0, (lesson.result as LearningResult.Interrupted).heardMs.toDouble(), 700.0)
        assertEquals(LEAD_IN + 60 + 60, lesson.seconds, 1.0)
    }

    @Test
    fun `bez muzyki nauka konczy sie po pieciu minutach mimo stukow igly`() {
        val lesson = learn(needleDrop(LEAD_IN) + runOut(300.0))
        assertEquals(LearningResult.NothingHeard, lesson.result)
        assertEquals(300.0, lesson.seconds, 1.0)
        assertTrue(lesson.progress.all { it.heardMs == 0L })
    }

    @Test
    fun `rozmowa przed opuszczeniem igly nie przerywa nauki`() {
        val talk = vinyl.music.cut(40.0, 12.0)
        val lesson = learn(surface(5.0, 8) + talk + surface(80.0, 7) + played + runOut(20.0))
        assertStarts(5.0 + 12 + 80, lesson.side)
    }

    @Test
    fun `reczny koniec uczy strony po 80 procentach`() {
        val audio = needleDrop(LEAD_IN) + played
        fun finishedAfter(seconds: Double) =
            SideLearner(vinyl.durationsMs).apply { audio.cut(0.0, LEAD_IN + seconds).chunks().forEach(::add) }.finish()

        assertEquals(LearningResult.NothingHeard, finishedAfter(0.0))
        val early = finishedAfter(vinyl.seconds * 0.7) as LearningResult.Interrupted
        assertEquals(vinyl.seconds * 700, early.heardMs.toDouble(), 700.0)
        assertStarts(LEAD_IN, (finishedAfter(vinyl.seconds * 0.9) as LearningResult.Learned).side)
    }

    @Test
    fun `miejsce z nauki wskazuje utwor i jego pozycje`() {
        val starts = listOf(10_000L, 210_000L, 400_000L)
        val durations = listOf(200_000L, 190_000L, 100_000L)
        fun placeAt(learnedMs: Long) = placeOnSide(learnedMs, starts, durations)
        assertEquals("przed muzyką", TrackPosition(0, 0), placeAt(3_000))
        assertEquals(TrackPosition(0, 0), placeAt(10_000))
        assertEquals(TrackPosition(0, 199_999), placeAt(209_999))
        assertEquals(TrackPosition(1, 0), placeAt(210_000))
        assertEquals(TrackPosition(2, 60_000), placeAt(460_000))
        assertEquals("po ostatnim utworze", TrackPosition(2, 100_000), placeAt(600_000))
        assertEquals(TrackPosition(0, 7_000), placeOnSide(7_000, listOf(0), listOf(60_000)))
    }

    @Test
    fun `miejsce uwzglednia predkosc gramofonu, ale nie myli jej z pauzami`() {
        val durations = List(3) { 600_000L }
        for (speed in listOf(0.98, 1.02)) {
            val starts = List(3) { (it * 600_000 / speed).toLong() }
            val end = placeOnSide(starts[2] + (590_000 / speed).toLong(), starts, durations)
            assertEquals(2, end.trackIndex)
            assertEquals("prędkość $speed", 590_000.0, end.positionMs.toDouble(), 1_500.0)
        }
        // Krótki utwór z pauzą dłuższą niż na Spotify, a po nim bardzo długi.
        val end = placeOnSide(103_000 + 1_300_000, listOf(0, 103_000), listOf(100_000, 1_400_000))
        assertEquals(1_300_000.0, end.positionMs.toDouble(), 10_000.0)
        // Na płycie pierwszy utwór jest skrócony o minutę: to nie jest powód, żeby przeskalować drugi.
        assertEquals(TrackPosition(1, 200_000), placeOnSide(500_000, listOf(0, 300_000), listOf(360_000, 240_000)))
    }

    @Test
    fun `nauka zaczeta 20 s po poczatku strony nie przesuwa Spotify`() {
        val durations = listOf(200_000L, 180_000L)
        val starts = listOf(-20_000L, 180_000L)
        assertEquals(TrackPosition(0, 20_000), placeOnSide(0, starts, durations))
        assertEquals(TrackPosition(1, 5_000), placeOnSide(185_000, starts, durations))
        assertEquals(-10_000L, lessonPlace(TrackPosition(0, 10_000), starts, durations))
    }

    @Test
    fun `miejsce ze Spotify wraca do tego samego miejsca z nauki`() {
        val lessons = listOf(
            listOf(10_000L, 210_000L, 400_000L) to listOf(200_000L, 190_000L, 100_000L),
            // Gramofon szybszy i wolniejszy o 2%.
            List(3) { it * 600_000L * 100 / 102 } to List(3) { 600_000L },
            List(3) { it * 600_000L * 100 / 98 } to List(3) { 600_000L },
            listOf(3_000L) to listOf(60_000L),
        )
        for ((starts, durations) in lessons) {
            for (learnedMs in starts.first()..starts.last() + 50_000 step 7_001) {
                val place = placeOnSide(learnedMs, starts, durations)
                // Końcówka dłuższa na płycie niż na Spotify nie ma tam swojego miejsca.
                if (place.positionMs == durations[place.trackIndex]) continue
                val back = lessonPlace(place, starts, durations)
                assertEquals("$starts", learnedMs.toDouble(), back.toDouble(), 2.0)
                assertEquals(place.trackIndex, placeOnSide(back, starts, durations).trackIndex)
            }
        }
    }

    @Test
    fun `koncowka utworu, ktorej nie ma na plycie, nie wchodzi w nastepny utwor`() {
        val starts = listOf(0L, 300_000L)
        val durations = listOf(360_000L, 240_000L)
        assertEquals(299_999, lessonPlace(TrackPosition(0, 350_000), starts, durations))
        assertEquals(300_000, lessonPlace(TrackPosition(1, 0), starts, durations))
        assertEquals("po ostatnim utworze", 540_000, lessonPlace(TrackPosition(1, 240_000), starts, durations))
    }

    private companion object {
        const val LEAD_IN = 10.0
        val vinyl = Vinyl(1, 48.0, 55.0, 42.0)
        val played = vinyl.heard(0.0, vinyl.seconds - 0.01)
    }
}
