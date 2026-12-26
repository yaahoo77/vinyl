package pl.winyl.core.audio

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generator „piosenek” do testów: akordy, bas, melodia o barwie głosu i perkusja, z sekcjami zwrotka/refren.
 * Ten sam [seed] daje zawsze ten sam dźwięk. [loopChorus] = true powtarza refren próbka w próbkę.
 */
class SyntheticSong(private val seed: Long, private val seconds: Double, private val loopChorus: Boolean = false) {
    private val rnd = Random(seed * 7919 + 17)
    private val out = FloatArray((seconds * SAMPLE_RATE).toInt())

    private val beat = 60.0 / (70 + rnd.nextInt(95))
    private val tuning = 440.0 * 2.0.pow((rnd.nextDouble() - 0.5) * 0.02)
    private val key = 40 + rnd.nextInt(12)
    private val scale = if (rnd.nextBoolean()) intArrayOf(0, 2, 4, 5, 7, 9, 11) else intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val swing = if (rnd.nextInt(3) == 0) 0.16 else 0.0
    private val drums = if (rnd.nextInt(5) == 0) 0.0 else 0.3 + rnd.nextDouble() * 0.7
    private val pad = timbre()
    private val pluck = timbre()
    private val voiceVibrato = 4.5 + rnd.nextDouble() * 2

    private class Timbre(val partials: DoubleArray, val stretch: Double, val decay: Double)

    private class Section(rnd: Random, val length: Int = 16) {
        val chords = IntArray(4) { rnd.nextInt(7) }
        val melody = IntArray(length * 2) { if (rnd.nextInt(10) < 3) REST else rnd.nextInt(10) }
        val kicks = BooleanArray(16) { it % 8 == 0 || rnd.nextInt(6) == 0 }
        val snares = BooleanArray(16) { it % 8 == 4 || rnd.nextInt(14) == 0 }
        val hats = BooleanArray(16) { it % 2 == 0 || rnd.nextInt(3) == 0 }
        val strum = BooleanArray(8) { it == 0 || rnd.nextInt(2) == 0 }
    }

    private fun timbre(): Timbre {
        val rolloff = 0.5 + rnd.nextDouble() * 1.3
        val partials = DoubleArray(4 + rnd.nextInt(9)) { (it + 1.0).pow(-rolloff) * (0.3 + 0.7 * rnd.nextDouble()) }
        return Timbre(partials, rnd.nextDouble() * 0.0006, 0.4 + rnd.nextDouble() * 2.5)
    }

    fun render(): FloatArray {
        val verse = Section(rnd)
        val chorus = Section(rnd)
        val bridge = Section(rnd)
        val order = listOf(verse, chorus, verse, chorus, bridge, chorus)
        var t = 0.0
        var index = 0
        var chorusStart = -1
        while (t < seconds) {
            val section = order[index++ % order.size]
            val from = (t * SAMPLE_RATE).toInt()
            val length = (section.length * beat * SAMPLE_RATE).toInt()
            if (loopChorus && section === chorus && chorusStart >= 0) {
                for (i in 0 until minOf(length, out.size - from)) out[from + i] = out[chorusStart + i]
            } else {
                play(section, t)
                if (section === chorus) chorusStart = from
            }
            t += section.length * beat
        }
        normalize(out, 0.12)
        return out
    }

    private fun play(section: Section, start: Double) {
        val beats = section.length
        for (b in 0 until beats) {
            val chord = section.chords[b / 4 % 4]
            val t = start + b * beat
            if (b % 4 == 0) for (n in 0..2) note(pad, pitch(chord + 2 * n, 1), t, 4 * beat, 0.16, 0.08)
            for (s in 0..1) if (section.strum[(b % 4) * 2 + s]) {
                val at = t + s * beat * 0.5 + jitter()
                for (n in 0..3) note(pluck, pitch(chord + 2 * n, 1), at + n * 0.012, beat, 0.2 * velocity(), 0.004)
            }
            note(pluck, pitch(chord, -1), t + jitter(), beat * 0.9, 0.45 * velocity(), 0.006)
            for (s in 0..1) {
                val step = section.melody[b * 2 + s]
                // Wokalista za każdym razem śpiewa trochę inaczej, więc refreny są podobne, ale nie identyczne.
                val sung = if (rnd.nextInt(6) == 0) step + rnd.nextInt(3) - 1 else step
                if (step != REST) voice(pitch(sung, 2), t + s * beat * (0.5 + swing) + jitter() * 2, beat * 0.55, 0.5 * velocity())
            }
            if (drums > 0) for (q in 0..3) {
                val slot = (b % 4) * 4 + q
                val at = t + q * beat / 4 + jitter() * 0.5
                if (section.kicks[slot]) kick(at, drums * velocity())
                if (section.snares[slot]) noiseHit(at, 0.12, 0.55 * drums * velocity(), 0.35)
                if (section.hats[slot]) noiseHit(at, 0.035, 0.22 * drums * velocity(), 0.95)
            }
        }
    }

    private fun jitter() = rnd.nextGaussian() * 0.006
    private fun velocity() = 0.7 + 0.3 * rnd.nextDouble()

    private fun pitch(degree: Int, octave: Int): Double {
        val d = degree + 7
        val midi = key + 12 * (octave + d / 7 - 1) + scale[d % 7]
        return tuning * 2.0.pow((midi - 69) / 12.0)
    }

    private fun note(timbre: Timbre, freq: Double, start: Double, length: Double, gain: Double, attack: Double) {
        for ((i, amplitude) in timbre.partials.withIndex()) {
            val h = i + 1
            val f = freq * h * sqrt(1 + timbre.stretch * h * h)
            if (f > SAMPLE_RATE * 0.47) break
            partial(f, start, length, gain * amplitude, attack, timbre.decay * (1 + 0.25 * i))
        }
    }

    /** Sinusoida z rekurencyjnego oscylatora, bo wywołanie sin() na próbkę byłoby za wolne dla 25 min muzyki. */
    private fun partial(freq: Double, start: Double, length: Double, gain: Double, attack: Double, decay: Double) {
        val from = maxOf(0, (start * SAMPLE_RATE).toInt())
        val n = minOf((length * SAMPLE_RATE).toInt(), out.size - from)
        val w = 2 * PI * freq / SAMPLE_RATE
        val phase = rnd.nextDouble() * 2 * PI
        val k = 2 * cos(w)
        var s1 = sin(phase - w)
        var s2 = sin(phase - 2 * w)
        val fall = exp(-decay / SAMPLE_RATE)
        val attackStep = minOf(1.0, 1 / (attack * SAMPLE_RATE))
        val releaseStep = 1 / (0.03 * SAMPLE_RATE)
        var envelope = gain
        var fadeIn = 0.0
        for (i in 0 until n) {
            val s = k * s1 - s2
            s2 = s1
            s1 = s
            envelope *= fall
            if (fadeIn < 1) fadeIn += attackStep
            val fadeOut = (n - i) * releaseStep
            out[from + i] += (s * envelope * fadeIn * if (fadeOut < 1) fadeOut else 1.0).toFloat()
        }
    }

    private fun voice(freq: Double, start: Double, length: Double, gain: Double) {
        val from = maxOf(0, (start * SAMPLE_RATE).toInt())
        val n = (length * SAMPLE_RATE).toInt()
        val formant1 = 350 + rnd.nextDouble() * 500
        val formant2 = 1000 + rnd.nextDouble() * 1400
        val harmonics = minOf(14, (4800 / freq).toInt())
        val gains = DoubleArray(harmonics) {
            val f = freq * (it + 1)
            gain * (exp(-((f - formant1) / 200).pow(2)) + 0.6 * exp(-((f - formant2) / 300).pow(2)) + 0.06)
        }
        val glide = -0.03 + rnd.nextDouble() * 0.04
        var phase = 0.0
        for (i in 0 until n) {
            val at = from + i
            if (at >= out.size) return
            val x = i.toDouble() / SAMPLE_RATE
            phase += 2 * PI * freq * (1 + glide * exp(-x * 25) + 0.006 * sin(2 * PI * voiceVibrato * x)) / SAMPLE_RATE
            val envelope = minOf(1.0, x / 0.03, (n - i) / (0.05 * SAMPLE_RATE))
            // Harmoniczne z rekurencji Czebyszewa: sin((h+1)p) = 2cos(p)sin(hp) - sin((h-1)p).
            val c = 2 * cos(phase)
            var previous = 0.0
            var current = sin(phase)
            var sum = 0.0
            for (g in gains) {
                sum += g * current
                val following = c * current - previous
                previous = current
                current = following
            }
            out[at] += (sum * envelope).toFloat()
        }
    }

    private fun kick(start: Double, gain: Double) {
        val from = maxOf(0, (start * SAMPLE_RATE).toInt())
        var phase = 0.0
        for (i in 0 until (0.18 * SAMPLE_RATE).toInt()) {
            if (from + i >= out.size) return
            val x = i.toDouble() / SAMPLE_RATE
            phase += 2 * PI * (48 + 140 * exp(-x * 40)) / SAMPLE_RATE
            out[from + i] += (gain * (sin(phase) * exp(-x * 18) + 0.3 * rnd.nextGaussian() * exp(-x * 400))).toFloat()
        }
    }

    private fun noiseHit(start: Double, decay: Double, gain: Double, highpass: Double) {
        val from = maxOf(0, (start * SAMPLE_RATE).toInt())
        var low = 0.0
        for (i in 0 until (decay * 4 * SAMPLE_RATE).toInt()) {
            if (from + i >= out.size) return
            val white = rnd.nextGaussian()
            low += 0.35 * (white - low)
            out[from + i] += (gain * 0.5 * (white - highpass * low) * exp(-i / (decay * SAMPLE_RATE))).toFloat()
        }
    }

    private companion object {
        const val REST = 100
    }
}

fun rms(x: FloatArray): Double = sqrt(x.sumOf { it.toDouble() * it } / x.size)

fun normalize(x: FloatArray, level: Double) {
    val gain = (level / maxOf(rms(x), 1e-9)).toFloat()
    for (i in x.indices) x[i] *= gain
}

fun FloatArray.cut(startSeconds: Double, seconds: Double): FloatArray {
    val from = (startSeconds * SAMPLE_RATE).toInt()
    return copyOfRange(from, from + (seconds * SAMPLE_RATE).toInt())
}

/** Fragment nagrany z gramofonu grającego [speed] razy szybciej: zmienia się i tempo, i wysokość. */
fun FloatArray.playedAt(speed: Double, startSeconds: Double, seconds: Double): FloatArray {
    val half = 12
    return FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
        val at = startSeconds * SAMPLE_RATE + i * speed
        val base = at.toInt()
        val fraction = at - base
        var sum = 0.0
        for (k in 1 - half..half) {
            val x = k - fraction
            val index = base + k
            if (index !in indices) continue
            val sinc = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
            sum += this[index] * sinc * (0.5 + 0.5 * cos(PI * x / half))
        }
        sum.toFloat()
    }
}

/** Szum pokoju: jaśniejszy lub ciemniejszy zależnie od [color] (0 = biały, bliżej 1 = dudniący). */
fun noise(size: Int, level: Double, seed: Long, color: Double = 0.7): FloatArray {
    val rnd = Random(seed)
    var state = 0.0
    val x = FloatArray(size) {
        state = color * state + rnd.nextGaussian()
        state.toFloat()
    }
    normalize(x, level)
    return x
}

fun FloatArray.withNoise(snrDb: Double, seed: Long, color: Double = 0.7): FloatArray {
    val added = noise(size, rms(this) * 10.0.pow(-snrDb / 20), seed, color)
    return FloatArray(size) { this[it] + added[it] }
}

/** Trzaski płyty: krótkie impulsy głośniejsze od muzyki, [perSecond] średnio na sekundę. */
fun FloatArray.withClicks(perSecond: Double, seed: Long, level: Double = maxOf(rms(this), 1e-4) * 8): FloatArray {
    val rnd = Random(seed)
    val x = copyOf()
    repeat((perSecond * size / SAMPLE_RATE).toInt()) {
        val at = rnd.nextInt(size)
        val gain = level * (0.3 + rnd.nextDouble()) * if (rnd.nextBoolean()) 1 else -1
        val decay = 3.0 + rnd.nextDouble() * 15
        for (i in 0 until 60) if (at + i < size) x[at + i] += (gain * exp(-i / decay) * cos(i * 0.9)).toFloat()
    }
    return x
}

/** Pogłos pokoju i pasmo małego głośnika z mikrofonem telefonu: bez basu, przytłumiona góra, nierówna charakterystyka. */
fun FloatArray.throughSmallSpeaker(seed: Long): FloatArray {
    val rnd = Random(seed)
    val taps = IntArray(40) { (rnd.nextDouble() * 0.25 * SAMPLE_RATE).toInt() + 20 }
    val gains = FloatArray(taps.size) { (rnd.nextGaussian() * 0.22 * exp(-taps[it] / (0.08 * SAMPLE_RATE))).toFloat() }
    val room = FloatArray(size) { i ->
        var sum = this[i]
        for (k in taps.indices) if (i >= taps[k]) sum += gains[k] * this[i - taps[k]]
        sum
    }
    val resonance = 700 + rnd.nextDouble() * 1500
    return room.biquad(highpass(350.0)).biquad(highpass(250.0)).biquad(lowpass(3200.0)).biquad(peaking(resonance, 8.0))
        .biquad(peaking(resonance * 1.7, -9.0))
}

private fun FloatArray.biquad(c: DoubleArray): FloatArray {
    var z1 = 0.0
    var z2 = 0.0
    return FloatArray(size) {
        val x = this[it].toDouble()
        val y = c[0] * x + z1
        z1 = c[1] * x - c[3] * y + z2
        z2 = c[2] * x - c[4] * y
        y.toFloat()
    }
}

// Współczynniki z „Audio EQ Cookbook” R. Bristow-Johnsona, Q = 0,707 (peaking: 1,5).
private fun highpass(f: Double): DoubleArray = design(f, 0.707) { c, a -> doubleArrayOf((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a) }

private fun lowpass(f: Double): DoubleArray = design(f, 0.707) { c, a -> doubleArrayOf((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a) }

private fun peaking(f: Double, gainDb: Double): DoubleArray {
    val g = 10.0.pow(gainDb / 40)
    return design(f, 1.5) { c, a -> doubleArrayOf(1 + a * g, -2 * c, 1 - a * g, 1 + a / g, -2 * c, 1 - a / g) }
}

private fun design(f: Double, q: Double, coefficients: (Double, Double) -> DoubleArray): DoubleArray {
    val w = 2 * PI * f / SAMPLE_RATE
    val raw = coefficients(cos(w), sin(w) / (2 * q))
    return DoubleArray(5) { raw[if (it < 3) it else it + 1] / raw[3] }
}

fun db(x: Double): Double = 20 * log10(x)
