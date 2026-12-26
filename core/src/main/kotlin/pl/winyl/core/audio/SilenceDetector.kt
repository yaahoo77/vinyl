package pl.winyl.core.audio

/** Przerwa bez muzyki, w ms od początku nasłuchu. */
data class Gap(val startMs: Long, val endMs: Long)

/**
 * Odróżnia muzykę od tła (szum płyty, trzaski, szum pokoju) w dźwięku 11025 Hz.
 *
 * Tło to najniższy poziom każdego prążka z ostatniej minuty, więc próg sam dopasowuje się do głośności,
 * a stały przydźwięk nie uchodzi za muzykę. Muzyka to blok, w którym wyraźnie ponad tło wystaje kilka prążków.
 */
class SilenceDetector {
    /** Zakończone przerwy. Ta, która jeszcze trwa, jest dopisywana na końcu. */
    val gaps: List<Gap>
        get() = if (silentSince < 0) finished.toList() else finished + Gap(toMs(silentSince), elapsedMs)

    /** Od ilu ms trwa cisza; 0, gdy gra muzyka. */
    val silentForMs: Long get() = if (silentSince < 0) 0 else elapsedMs - toMs(silentSince)

    private val elapsedMs: Long get() = toMs(blocks) + buffered * 1000L / SAMPLE_RATE

    private val finished = ArrayList<Gap>()
    private var silentSince = -1
    private var quietRun = 0
    private var loudRun = 0

    private val block = FloatArray(BLOCK)
    private var buffered = 0
    private var blocks = 0

    private val spectrum = PowerSpectrum(WINDOW_SIZE)
    private val frame = FloatArray(LAST_BIN + 1)
    private val history = Array(BINS) { FloatArray(FRAMES) }
    private val recent = Array(STEADY_BLOCKS) { FloatArray(BINS) }
    private var olderMinimum = FloatArray(BINS) { Float.MAX_VALUE }
    private var newerMinimum = FloatArray(BINS) { Float.MAX_VALUE }

    fun add(samples: FloatArray, count: Int = samples.size) {
        var read = 0
        while (read < count) {
            val n = minOf(BLOCK - buffered, count - read)
            samples.copyInto(block, buffered, read, read + n)
            buffered += n
            read += n
            if (buffered == BLOCK) {
                buffered = 0
                analyseBlock()
            }
        }
    }

    private fun analyseBlock() {
        val levels = recent[blocks % STEADY_BLOCKS]
        measure(levels)
        if (blocks == 0) smooth(levels).copyInto(olderMinimum)
        if (blocks % MEMORY_BLOCKS == MEMORY_BLOCKS - 1) {
            olderMinimum = newerMinimum
            newerMinimum = FloatArray(BINS) { Float.MAX_VALUE }
        }
        blocks++
        var stray = 0
        val steadyNoise = blocks >= STEADY_BLOCKS && isSteadyNoise()
        for (b in 0 until BINS) {
            newerMinimum[b] = minOf(newerMinimum[b], levels[b])
            if (steadyNoise) {
                olderMinimum[b] = recent.minOf { it[b] }
                newerMinimum[b] = olderMinimum[b]
            }
            if (levels[b] > minOf(olderMinimum[b], newerMinimum[b]) * MUSIC_RATIO) stray++
        }
        update(quiet = stray <= MAX_STRAY_BINS)
    }

    private fun update(quiet: Boolean) {
        if (quiet) {
            quietRun++
            loudRun = 0
            if (silentSince < 0 && quietRun >= MIN_SILENCE_BLOCKS) silentSince = blocks - quietRun
        } else {
            loudRun++
            quietRun = 0
            if (silentSince >= 0 && loudRun >= MIN_MUSIC_BLOCKS) {
                finished += Gap(toMs(silentSince), toMs(blocks - loudRun))
                silentSince = -1
            }
        }
    }

    /** Mediana po krótkich oknach: trzask psuje jedno-dwa okna z bloku, więc nie zmienia wyniku. */
    private fun measure(out: FloatArray) {
        for (f in 0 until FRAMES) {
            spectrum.compute(block, f * WINDOW_HOP, frame)
            for (b in 0 until BINS) history[b][f] = frame[FIRST_BIN + b]
        }
        for (b in 0 until BINS) {
            history[b].sort()
            out[b] = history[b][FRAMES / 2] + SILENCE_POWER
        }
    }

    /**
     * Gładkie widmo, które nie zmienia się od kilku bloków, to nowe tło, np. po opuszczeniu igły albo włączeniu
     * wentylatora. Muzyka grająca równo jak szum prawie się nie zdarza, a czekanie na minimum trwałoby minutę.
     */
    private fun isSteadyNoise(): Boolean {
        var stray = 0
        val mean = FloatArray(BINS) { b -> recent.sumOf { it[b].toDouble() }.toFloat() / STEADY_BLOCKS }
        val smooth = smooth(mean)
        for (b in 0 until BINS) {
            val steady = recent.all { it[b] < mean[b] * STEADY_RATIO && it[b] * STEADY_RATIO > mean[b] }
            if (!steady || mean[b] > smooth[b] * TONAL_RATIO) stray++
        }
        return stray <= MAX_STRAY_BINS
    }

    private fun smooth(levels: FloatArray) = FloatArray(BINS) { b ->
        val near = levels.copyOfRange(maxOf(0, b - SMOOTH_BINS), minOf(BINS, b + SMOOTH_BINS + 1))
        near.sort()
        near[near.size / 2]
    }

    private fun toMs(block: Int): Long = block * 1000L * BLOCK / SAMPLE_RATE

    private companion object {
        const val WINDOW_SIZE = 256
        const val WINDOW_HOP = 128
        const val FRAMES = 42
        const val BLOCK = (FRAMES + 1) * WINDOW_HOP
        const val FIRST_BIN = 7
        const val LAST_BIN = 104
        const val BINS = LAST_BIN - FIRST_BIN + 1
        const val SMOOTH_BINS = 5
        const val SILENCE_POWER = 1e-8f
        const val MEMORY_BLOCKS = 60
        const val STEADY_BLOCKS = 4
        const val MUSIC_RATIO = 4f
        const val STEADY_RATIO = 2f
        const val TONAL_RATIO = 2.5f
        const val MAX_STRAY_BINS = 4
        const val MIN_SILENCE_BLOCKS = 3
        const val MIN_MUSIC_BLOCKS = 2
    }
}
