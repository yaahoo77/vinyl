package pl.winyl.core.listening

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.Fingerprinter
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SyntheticSong
import pl.winyl.core.audio.cut
import pl.winyl.core.audio.withNoise

class RecognizerTest {
    /** [states] bez powtórzeń z rzędu; ostatni jest końcowy, jeśli dźwięku wystarczyło. */
    private class Hearing(val states: List<Recognition>, val seconds: Double) {
        val result get() = states.last()

        fun assertFound(side: Int, fromSecond: Double, speed: Double = 1.0) {
            val found = result as? Recognition.Found ?: error("$states po $seconds s")
            assertEquals(side.toLong(), found.sideId)
            assertEquals(fromSecond + seconds * speed, found.positionMs / 1000.0, 1.0)
        }
    }

    private fun hear(
        audio: FloatArray,
        index: FingerprintIndex = shelf,
        chunk: Int = CHUNK,
        recognizer: Recognizer = Recognizer(index),
    ): Hearing {
        val states = mutableListOf<Recognition>()
        var samples = 0
        for (part in audio.chunks(chunk)) {
            samples += part.size
            val state = recognizer.add(part)
            if (state != states.lastOrNull()) states += state
            if (state != Recognition.Waiting && state != Recognition.Listening) break
        }
        return Hearing(states, samples.toDouble() / SAMPLE_RATE)
    }

    @Test
    fun `plyta grajaca juz w chwili wlaczenia jest rozpoznana od srodka w 10-15 s`() {
        for ((side, vinyl) in vinyls.withIndex()) {
            val from = 21.0 + 13 * side
            val hearing = hear(vinyl.heard(from, 20.0).withNoise(10.0, 3))
            hearing.assertFound(side, from)
            assertTrue("${hearing.seconds} s", hearing.seconds in 10.0..15.5)
            assertEquals(listOf(Recognition.Waiting, Recognition.Listening), hearing.states.dropLast(1))
        }
    }

    @Test
    fun `cisza i stuk igly przed muzyka to jeszcze nie sluchanie`() {
        val hearing = hear(needleDrop(40.0) + vinyls[0].heard(0.0, 20.0))
        hearing.assertFound(0, -40.0)
        assertEquals(listOf(Recognition.Waiting, Recognition.Listening), hearing.states.dropLast(1))
        assertTrue("${hearing.seconds} s", hearing.seconds in 47.0..56.0)
        assertEquals(listOf(Recognition.Waiting), hear(needleDrop(40.0) + runOut(60.0)).states)
    }

    @Test
    fun `przerwa miedzy utworami nie zeruje postepu`() {
        val vinyl = vinyls[1]
        for (before in listOf(1.0, 5.0, 8.0)) {
            val from = vinyl.starts[1] - PAUSE_SECONDS - before
            val hearing = hear(vinyl.heard(from, 25.0).withNoise(20.0, 4))
            hearing.assertFound(1, from)
            assertTrue("$before s przed przerwą: ${hearing.seconds} s", hearing.seconds < 18.5)
        }
    }

    @Test
    fun `dluga cisza zaczyna sluchanie od nowa`() {
        val lifted = vinyls[0].heard(30.0, 8.0) + surface(20.0, 2) + vinyls[2].heard(50.0, 20.0)
        val hearing = hear(lifted)
        hearing.assertFound(2, 50.0 - 28)
        val waiting = listOf(Recognition.Waiting, Recognition.Listening)
        assertEquals(waiting + waiting, hearing.states.dropLast(1))
        assertTrue("${hearing.seconds} s", hearing.seconds > 28 + 9)
    }

    @Test
    fun `nieznana plyta to Unknown po 45 s`() {
        val stranger = Vinyl(50, 60.0)
        for (index in listOf(shelf, FingerprintIndex())) {
            val hearing = hear(stranger.heard(2.0, 57.0).withNoise(15.0, 5), index)
            assertEquals(Recognition.Unknown, hearing.result)
            assertEquals(45.0, hearing.seconds, 1.0)
        }
    }

    @Test
    fun `piec minut bez muzyki to NothingHeard, takze po krotkim graniu`() {
        val silence = hear(surface(310.0))
        assertEquals(listOf(Recognition.Waiting, Recognition.NothingHeard), silence.states)
        assertEquals(300.0, silence.seconds, 1.0)

        val stopped = hear(vinyls[0].heard(10.0, 8.0) + surface(320.0))
        assertEquals(Recognition.NothingHeard, stopped.result)
        assertEquals(8 + 300.0, stopped.seconds, 12.0)
    }

    @Test
    fun `powtorzony refren czeka na dalszy ciag`() {
        val chorus = SyntheticSong(902, 25.0).render()
        val side = SyntheticSong(901, 40.0).render() + chorus + SyntheticSong(903, 40.0).render() + chorus +
            SyntheticSong(904, 30.0).render()
        val index = FingerprintIndex().apply { put(7, Fingerprinter().apply { add(side) }.finish()) }
        // Drugi refren: 105-130 s.
        val hearing = hear(side.cut(107.0, 50.0).withNoise(20.0, 6), index)
        hearing.assertFound(7, 107.0)
        assertTrue("${hearing.seconds} s", hearing.seconds > 23)
    }

    @Test
    fun `strona w kolko taka sama daje strone bez miejsca`() {
        val loop = SyntheticSong(905, 60.0).render()
        val index = FingerprintIndex().apply { put(7, Fingerprinter().apply { add(loop + loop) }.finish()) }
        val hearing = hear(loop.cut(5.0, 50.0).withNoise(20.0, 6), index)
        assertEquals(Recognition.SideOnly(7), hearing.result)
        assertEquals(45.0, hearing.seconds, 1.0)
    }

    @Test
    fun `plyta w spodziewanym miejscu jest poznana juz po kilku sekundach`() {
        for ((side, vinyl) in vinyls.withIndex()) {
            val from = 31.0 + 13 * side
            val audio = vinyl.heard(from, 20.0).withNoise(8.0, 3)
            val nearby = Recognizer(shelf) { id, ms -> id == side.toLong() && ms in 30_000..70_000 }
            val near = hear(audio, recognizer = nearby)
            near.assertFound(side, from)
            assertTrue("${near.seconds} s", near.seconds < 8.5)
            // Inne oczekiwania nie zmieniają wyniku.
            val elsewhere = Recognizer(shelf) { id, ms -> id == side.toLong() && ms > 90_000 }
            hear(audio, recognizer = elsewhere).assertFound(side, from)
        }
    }

    @Test
    fun `cisza i obca muzyka nie udaja plyty w spodziewanym miejscu`() {
        val isExpected = { id: Long, ms: Long -> id == 0L && ms in 58_000..62_000 }
        val stranger = Vinyl(50, 60.0)
        assertEquals(Recognition.Waiting, hear(runOut(40.0), recognizer = Recognizer(shelf, isExpected)).result)
        val music = hear(stranger.heard(2.0, 57.0), recognizer = Recognizer(shelf, isExpected))
        assertEquals(Recognition.Unknown, music.result)
    }

    @Test
    fun `wielkosc porcji nie przesuwa miejsca`() {
        for (chunk in listOf(300, SAMPLE_RATE, 13 * SAMPLE_RATE)) {
            hear(vinyls[0].heard(33.0, 26.0).withNoise(15.0, 7), chunk = chunk).assertFound(0, 33.0)
        }
    }

    @Test
    fun `od nauki do miejsca w Spotify przy innej predkosci i szumie`() {
        for ((learnSpeed, playSpeed) in listOf(1.0 to 0.98, 1.0 to 1.02, 1.01 to 0.99)) {
            val vinyl = vinyls[0]
            val heard = needleDrop(8.0) + vinyl.heard(0.0, vinyl.seconds / learnSpeed - 0.1, learnSpeed) + runOut(20.0)
            val learner = SideLearner(vinyl.durationsMs)
            val result = heard.withNoise(20.0, 8).chunks().firstNotNullOf(learner::add)
            val side = (result as LearningResult.Learned).side
            val index = FingerprintIndex().apply { put(3, side.fingerprint) }

            for (from in listOf(12.0, 60.0, 115.0)) {
                val label = "nauka $learnSpeed, granie $playSpeed, od $from s"
                val hearing = hear(vinyl.heard(from, 25.0, playSpeed, seed = 9).withNoise(8.0, 9), index)
                val found = hearing.result as? Recognition.Found ?: error("$label: ${hearing.states}")
                val place = placeOnSide(found.positionMs, side.trackStartsMs, vinyl.durationsMs)
                val actual = vinyl.starts[place.trackIndex] + place.positionMs / 1000.0
                val error = actual - (from + hearing.seconds * playSpeed)
                assertTrue("$label: błąd $error s", abs(error) < 1.5)
            }
        }
    }

    private companion object {
        val vinyls = List(3) { Vinyl(it + 1L, 48.0, 55.0, 42.0) }
        val shelf = FingerprintIndex().apply {
            vinyls.forEachIndexed { i, vinyl ->
                val heard = vinyl.heard(0.0, vinyl.seconds - 0.1, seed = 20)
                put(i.toLong(), Fingerprinter().apply { add(heard) }.finish())
            }
        }
    }
}
