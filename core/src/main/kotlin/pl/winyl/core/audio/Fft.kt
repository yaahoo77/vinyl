package pl.winyl.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Widmo mocy okna o długości [size] (potęga dwójki) z oknem Hanna. Nie jest bezpieczne wątkowo. */
internal class PowerSpectrum(private val size: Int) {
    private val bits = Integer.numberOfTrailingZeros(size)
    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
    private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sines = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }
    private val re = FloatArray(size)
    private val im = FloatArray(size)

    init {
        require(size >= 2 && Integer.bitCount(size) == 1)
    }

    /** Liczy widmo próbek od [offset] i wpisuje pierwsze [out].size prążków. */
    fun compute(samples: FloatArray, offset: Int, out: FloatArray) {
        for (i in 0 until size) {
            re[Integer.reverse(i) ushr (32 - bits)] = samples[offset + i] * window[i]
        }
        im.fill(0f)
        var half = 1
        while (half < size) {
            val step = size / (2 * half)
            for (start in 0 until size step 2 * half) {
                for (k in 0 until half) {
                    val c = cosines[k * step]
                    val s = sines[k * step]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * c + im[b] * s
                    val ti = im[b] * c - re[b] * s
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
            }
            half *= 2
        }
        for (i in out.indices) out[i] = re[i] * re[i] + im[i] * im[i]
    }
}
