package pl.winyl.core.audio

/**
 * Odcisk strony płyty: [hashes] i [frames] są równoległe i posortowane według hasha.
 * Do zapisania w bazie wystarczą te dwie tablice.
 */
class Fingerprint(val hashes: IntArray, val frames: IntArray) {
    init {
        require(hashes.size == frames.size)
    }

    companion object {
        fun frameToMs(frame: Int): Long = frame * 1000L * HOP / SAMPLE_RATE
    }
}

/** Uczy się strony z kolejnych porcji dźwięku 11025 Hz. Nie przechowuje dźwięku, tylko szczyty spektrogramu. */
class Fingerprinter {
    private val finder = PeakFinder()

    fun add(samples: FloatArray, count: Int = samples.size) = finder.add(samples, count)

    fun finish(): Fingerprint {
        val packed = LongArray(finder.peaks.size * FAN_OUT)
        var n = 0
        forEachLandmark(finder.peaks, 1f, FAN_OUT, 0) { hash, frame -> packed[n++] = hash.toLong() shl 32 or frame.toLong() }
        packed.sort(0, n)
        return Fingerprint(IntArray(n) { (packed[it] ushr 32).toInt() }, IntArray(n) { packed[it].toInt() })
    }
}
