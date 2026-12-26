package pl.winyl.core.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

internal const val WINDOW = 2048
internal const val HOP = 512

// Pasmo 300-4500 Hz: niżej mały głośnik nic nie oddaje, wyżej jest głównie szum.
internal const val MIN_BIN = 56
internal const val MAX_BIN = 836
private const val PEAK_FRAMES = 8
private const val PEAK_BINS = 50

// Dwukrotność (ln 2) zwykłego poziomu prążka. Stały ton ani cyfrowa cisza nie dają szczytów.
private const val PEAK_PROMINENCE = 0.7f
private const val TREND = 0.05f

internal const val FAN_OUT = 6
internal const val BIN_QUANT = 2f
internal const val MIN_FRAME_GAP = 1
internal const val MAX_FRAME_GAP = 63
internal const val MAX_BIN_GAP = 63

/** Lokalne maksimum spektrogramu. [bin] jest ułamkowy, żeby dało się go dokładnie przeskalować do innej prędkości. */
internal class Peak(val frame: Int, val bin: Float)

/** Strumieniowo wyznacza szczyty spektrogramu. W pamięci trzyma tylko ostatnie okno dźwięku. */
internal class PeakFinder {
    val peaks = ArrayList<Peak>()

    private val spectrum = PowerSpectrum(WINDOW)
    private val pending = FloatArray(WINDOW)
    private var pendingCount = 0
    private val power = FloatArray(MAX_BIN + 2)
    private val trend = FloatArray(MAX_BIN + 2)

    private val rows = Array(2 * PEAK_FRAMES + 1) { FloatArray(MAX_BIN + 2) { Float.NEGATIVE_INFINITY } }
    private val rowMaxima = Array(rows.size) { FloatArray(MAX_BIN + 2) { Float.NEGATIVE_INFINITY } }
    private var frame = 0

    fun add(samples: FloatArray, count: Int) {
        var read = 0
        while (read < count) {
            val n = minOf(WINDOW - pendingCount, count - read)
            samples.copyInto(pending, pendingCount, read, read + n)
            pendingCount += n
            read += n
            if (pendingCount == WINDOW) {
                analyseFrame()
                pending.copyInto(pending, 0, HOP, WINDOW)
                pendingCount = WINDOW - HOP
            }
        }
    }

    private fun analyseFrame() {
        spectrum.compute(pending, 0, power)
        val row = rows[frame % rows.size]
        for (b in MIN_BIN - 1..MAX_BIN + 1) {
            val level = 0.5f * ln(power[b] + SILENCE_POWER)
            if (frame == 0) trend[b] = level
            row[b] = level - trend[b]
            trend[b] += TREND * (level - trend[b])
        }
        val maxima = rowMaxima[frame % rows.size]
        for (b in MIN_BIN..MAX_BIN) {
            var max = Float.NEGATIVE_INFINITY
            for (i in maxOf(MIN_BIN, b - PEAK_BINS)..minOf(MAX_BIN, b + PEAK_BINS)) if (row[i] > max) max = row[i]
            maxima[b] = max
        }
        if (frame >= PEAK_FRAMES) findPeaks(frame - PEAK_FRAMES)
        frame++
    }

    private fun findPeaks(center: Int) {
        val row = rows[center % rows.size]
        val maxima = rowMaxima[center % rows.size]
        for (b in MIN_BIN..MAX_BIN) {
            val value = row[b]
            if (value < maxima[b] || value < PEAK_PROMINENCE) continue
            if (rowMaxima.all { it[b] <= value }) peaks += Peak(center, b + peakOffset(row[b - 1], value, row[b + 1]))
        }
    }

    /** Wierzchołek paraboli przez trzy sąsiednie prążki. */
    private fun peakOffset(left: Float, center: Float, right: Float): Float {
        val curvature = left - 2 * center + right
        return if (curvature >= 0f) 0f else (0.5f * (left - right) / curvature).coerceIn(-0.5f, 0.5f)
    }

    private companion object {
        // Moc szumu kwantyzacji 16 bitów w jednym prążku. Bez tego cyfrowa cisza dawałaby przypadkowe szczyty.
        const val SILENCE_POWER = 1e-7f
    }
}

/**
 * Woła [action] (hash, ramka) dla par szczytów po sprowadzeniu dźwięku granego z prędkością [speed] do prędkości 1.
 * [probe] dokłada hashe z odstępem ramek mniejszym i większym o tyle, bo szczyt często trafia ramkę obok.
 */
internal inline fun forEachLandmark(peaks: List<Peak>, speed: Float, fanOut: Int, probe: Int, action: (Int, Int) -> Unit) {
    for (i in peaks.indices) {
        val anchor = peaks[i]
        val anchorFrame = (anchor.frame * speed).roundToInt()
        val anchorBin = (anchor.bin / speed / BIN_QUANT).roundToInt()
        var paired = 0
        var j = i + 1
        while (j < peaks.size && paired < fanOut) {
            val target = peaks[j++]
            val frameGap = (target.frame * speed).roundToInt() - anchorFrame
            if (frameGap > MAX_FRAME_GAP) break
            val binGap = (target.bin / speed / BIN_QUANT).roundToInt() - anchorBin
            if (frameGap < MIN_FRAME_GAP || abs(binGap) > MAX_BIN_GAP) continue
            paired++
            val pair = (anchorBin shl 13) or ((binGap + MAX_BIN_GAP) shl 6)
            for (gap in maxOf(0, frameGap - probe)..minOf(MAX_FRAME_GAP, frameGap + probe)) action(pair or gap, anchorFrame)
        }
    }
}
