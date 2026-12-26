package pl.winyl.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DecimatorTest {
    private fun tone(hz: Double) = ShortArray(MIC_SAMPLE_RATE) { (10_000 * sin(2 * PI * hz * it / MIC_SAMPLE_RATE)).toInt().toShort() }

    private fun gainDb(hz: Double): Double {
        val out = Decimator().process(tone(hz))
        return db(rms(out.copyOfRange(200, out.size)) / (10_000 / 32768.0 / kotlin.math.sqrt(2.0)))
    }

    @Test
    fun `przepuszcza pasmo odcisku i tlumi aliasy`() {
        for (hz in listOf(300.0, 1000.0, 4000.0, 4500.0)) assertEquals("$hz Hz", 0.0, gainDb(hz), 0.5)
        for (hz in listOf(6600.0, 8000.0, 11_500.0, 15_000.0, 20_000.0)) assertTrue("$hz Hz: ${gainDb(hz)} dB", gainDb(hz) < -45)
    }

    @Test
    fun `bufory dowolnej wielkosci daja ten sam dzwiek`() {
        val input = tone(700.0)
        val whole = Decimator().process(input)
        assertEquals(SAMPLE_RATE, whole.size)
        val decimator = Decimator()
        val parts = (input.indices step 1001).flatMap { from ->
            val part = input.copyOfRange(from, minOf(from + 1001, input.size))
            decimator.process(part).asList()
        }
        assertArrayEquals(whole, parts.toFloatArray(), 0f)
    }
}
