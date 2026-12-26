package pl.winyl.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceDetectorTest {
    private fun detect(audio: FloatArray) = SilenceDetector().apply { add(audio) }
    private fun scaled(audio: FloatArray, gain: Float) = FloatArray(audio.size) { audio[it] * gain }
    private fun mixed(a: FloatArray, b: FloatArray) = FloatArray(a.size) { a[it] + b[it] }
    private fun surface(seconds: Double, level: Double = 0.002, seed: Long = 4) =
        noise((seconds * SAMPLE_RATE).toInt(), level, seed).withClicks(3.0, seed, 0.05)

    private val song = SyntheticSong(11, 60.0).render()

    @Test
    fun `szum z trzaskami to cisza`() {
        for (level in listOf(0.0005, 0.005, 0.05)) assertEquals(30_000.0, detect(surface(30.0, level)).silentForMs.toDouble(), 500.0)
    }

    @Test
    fun `muzyka nie jest cisza, takze cicha po glosnej`() {
        val audio = song + scaled(song, 0.05f)
        val detector = detect(mixed(audio, surface(120.0)))
        assertEquals(0, detector.silentForMs)
        assertTrue("${detector.gaps}", detector.gaps.isEmpty())
    }

    @Test
    fun `liczy cisze od konca muzyki i znajduje przerwe`() {
        val pause = FloatArray(3 * SAMPLE_RATE)
        val audio = song + pause + song + FloatArray(20 * SAMPLE_RATE)
        val detector = detect(mixed(audio, surface(143.0)))
        assertEquals(20_000.0, detector.silentForMs.toDouble(), 1000.0)
        assertEquals("${detector.gaps}", 2, detector.gaps.size)
        assertEquals(63_000.0, detector.gaps[0].endMs.toDouble(), 1000.0)
    }

    @Test
    fun `wyciszenie utworu nie daje ciszy, dopoki slychac muzyke`() {
        // Spadek 2 dB na sekundę od poziomu 36 dB nad szumem: po 12 s muzyka jest jeszcze 12 dB nad nim.
        val faded = FloatArray(song.size) { song[it] * Math.pow(10.0, -0.1 * maxOf(0.0, it / 11025.0 - 30)).toFloat() }
        val audio = mixed(faded, surface(60.0))
        assertEquals(0, detect(audio.cut(0.0, 42.0)).silentForMs)
        assertTrue(detect(audio).silentForMs in 3_000..18_000)
    }

    @Test
    fun `glosniejsze tlo po opuszczeniu igly i stuki rowka koncowego to nadal cisza`() {
        val audio = surface(40.0, 0.0005) + surface(40.0, 0.01, 5)
        for (at in audio.indices step (1.8 * SAMPLE_RATE).toInt()) for (i in 0 until 300) if (at + i < audio.size) audio[at + i] += 0.1f
        assertTrue(detect(audio).silentForMs > 35_000)
    }
}
