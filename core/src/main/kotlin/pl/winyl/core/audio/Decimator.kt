package pl.winyl.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Częstotliwość, w której pracuje cały moduł. */
const val SAMPLE_RATE = 11025

/** Częstotliwość wejścia [Decimator], czyli mikrofonu. */
const val MIC_SAMPLE_RATE = 44100

/** Zamienia kolejne bufory PCM 16-bit mono 44100 Hz na próbki 11025 Hz w zakresie -1..1. */
class Decimator {
    private val history = FloatArray(TAPS)
    private var next = 0
    private var phase = 0

    fun process(input: ShortArray, count: Int = input.size): FloatArray {
        val out = FloatArray((phase + count) / FACTOR)
        var written = 0
        for (i in 0 until count) {
            history[next] = input[i] / 32768f
            next = (next + 1) % TAPS
            if (++phase == FACTOR) {
                phase = 0
                out[written++] = filtered()
            }
        }
        return out
    }

    private fun filtered(): Float {
        var sum = 0f
        var k = 0
        for (i in next until TAPS) sum += history[i] * FILTER[k++]
        for (i in 0 until next) sum += history[i] * FILTER[k++]
        return sum
    }

    private companion object {
        const val FACTOR = MIC_SAMPLE_RATE / SAMPLE_RATE
        const val TAPS = 97

        // Odcisk używa pasma do 4,5 kHz, więc aliasy mogą spadać tylko powyżej niego: 11025 - 4500 = 6525 Hz.
        const val CUTOFF_HZ = 5400.0

        val FILTER: FloatArray = run {
            val taps = DoubleArray(TAPS) {
                val x = it - (TAPS - 1) / 2.0
                val fc = CUTOFF_HZ / MIC_SAMPLE_RATE
                val sinc = if (x == 0.0) 2 * fc else sin(2 * PI * fc * x) / (PI * x)
                sinc * (0.54 - 0.46 * cos(2 * PI * it / (TAPS - 1)))
            }
            val gain = taps.sum()
            FloatArray(TAPS) { (taps[it] / gain).toFloat() }
        }
    }
}
