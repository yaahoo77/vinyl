package pl.winyl.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RecognitionTest {
    private fun assertFound(side: Int, start: Double, seconds: Double, speed: Double = 1.0, distort: (FloatArray) -> FloatArray) {
        val label = "strona $side od $start s, $seconds s, prędkość $speed"
        val match = index.match(distort(songs[side].playedAt(speed, start, seconds)))
        assertNotNull(label, match)
        assertEquals(label, side.toLong(), match!!.sideId)
        val error = match.positionMs / 1000.0 - (start + seconds * speed)
        assertTrue("$label: błąd pozycji $error s", abs(error) < 1)
        assertEquals(label, speed, match.speedRatio.toDouble(), 0.005)
    }

    @Test
    fun `poznaje strone od srodka z 10 i 15 s`() {
        for (side in songs.indices) for (seconds in listOf(10.0, 15.0)) {
            assertFound(side, 23.0 + 7 * side, seconds) { it.throughSmallSpeaker(3) }
        }
    }

    @Test
    fun `poznaje w szumie pokoju`() {
        for (side in songs.indices) for (snr in listOf(20.0, 10.0, 5.0)) {
            assertFound(side, 31.3 + 5 * side, 15.0) { it.throughSmallSpeaker(3).withNoise(snr, side + 40L) }
        }
    }

    @Test
    fun `poznaje mimo trzaskow i innej glosnosci`() {
        for (side in songs.indices) assertFound(side, 40.7 + 3 * side, 10.0) { x ->
            val quiet = x.withClicks(5.0, side + 50L)
            normalize(quiet, 0.004)
            quiet
        }
    }

    @Test
    fun `poznaje przy predkosci do 2 procent`() {
        for (side in songs.indices) for (speed in listOf(0.98, 0.99, 1.0, 1.01, 1.02)) {
            assertFound(side, 52.1 + 4 * side, 15.0, speed) { it }
        }
    }

    @Test
    fun `poznaje przy predkosci, szumie, trzaskach i malym glosniku naraz`() {
        for (side in songs.indices) for (speed in listOf(0.98, 1.02)) {
            assertFound(side, 60.9 + 4 * side, 15.0, speed) { it.throughSmallSpeaker(9).withNoise(10.0, side + 60L).withClicks(3.0, side + 70L) }
        }
    }

    @Test
    fun `nieznane plyty, szum i cisza daja null`() {
        val hits = (1L..40L).count { seed ->
            val unknown = SyntheticSong(5000 + seed, 16.0).render().cut(1.0, 15.0)
            index.match(unknown.throughSmallSpeaker(seed).withNoise(15.0, seed)) != null
        }
        assertEquals("fałszywe trafienia na 40 nieznanych próbek", 0, hits)
        for (color in listOf(0.0, 0.7, 0.95)) assertNull(index.match(noise(15 * SAMPLE_RATE, 0.01, 8, color).withClicks(3.0, 9)))
        assertNull(index.match(FloatArray(15 * SAMPLE_RATE)))
        assertNull(FingerprintIndex().match(songs[0].cut(20.0, 10.0)))
    }

    @Test
    fun `identyczny refren daje strone i druga mozliwa pozycje`() {
        // Ta sama partia dwa razy: próbka ze środka pasuje do obu miejsc jednakowo.
        val verse = SyntheticSong(901, 40.0).render()
        val chorus = SyntheticSong(902, 25.0).render()
        val side = verse + chorus + SyntheticSong(903, 40.0).render() + chorus
        val looped = FingerprintIndex().apply { put(1, learn(side)) }
        val match = looped.match(chorus.cut(6.0, 12.0).withNoise(15.0, 1))!!
        val places = listOf(match.positionMs, match.alternativePositionMs!!).sorted()
        assertEquals(58_000.0, places[0].toDouble(), 1000.0)
        assertEquals(123_000.0, places[1].toDouble(), 1000.0)
    }

    @Test
    fun `to samo nagranie na dwoch stronach nie jest zgadywane`() {
        val copy = FingerprintIndex().apply { put(1, learn(songs[0])); put(2, learn(songs[0])) }
        assertNull(copy.match(songs[0].cut(30.0, 12.0)))
        copy.remove(2)
        assertEquals(1L, copy.match(songs[0].cut(30.0, 12.0))!!.sideId)
    }

    @Test
    fun `odcisk nie zalezy od wielkosci buforow`() {
        val whole = learn(songs[1])
        val streamed = Fingerprinter()
        for (from in songs[1].indices step 777) streamed.add(songs[1].copyOfRange(from, minOf(from + 777, songs[1].size)))
        val parts = streamed.finish()
        assertArrayEquals(whole.hashes, parts.hashes)
        assertArrayEquals(whole.frames, parts.frames)
    }

    private companion object {
        fun learn(audio: FloatArray) = Fingerprinter().apply { add(audio) }.finish()

        val songs = List(6) { SyntheticSong(it + 1L, 110.0).render() }
        val index = FingerprintIndex().apply {
            songs.forEachIndexed { i, x -> put(i.toLong(), learn(x.throughSmallSpeaker(7).withNoise(25.0, i + 20L).withClicks(1.0, i + 30L))) }
        }
    }
}
