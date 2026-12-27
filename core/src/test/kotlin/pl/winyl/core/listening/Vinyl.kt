package pl.winyl.core.listening

import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SyntheticSong
import pl.winyl.core.audio.cut
import pl.winyl.core.audio.noise
import pl.winyl.core.audio.playedAt
import pl.winyl.core.audio.throughSmallSpeaker
import pl.winyl.core.audio.withClicks

/** Porcja z mikrofonu telefonu: ok. 0,1 s. */
const val CHUNK = 1024
const val PAUSE_SECONDS = 2.5

/** Strona płyty z kilku syntetycznych utworów. [music] to samo nagranie, bez szumu płyty. */
class Vinyl(seed: Long, vararg lengths: Double) {
    val durationsMs = lengths.map { (it * 1000).toLong() }
    val music: FloatArray = lengths
        .mapIndexed { i, seconds -> SyntheticSong(seed * 100 + i, seconds).render() }
        .reduce { side, song -> side + FloatArray((PAUSE_SECONDS * SAMPLE_RATE).toInt()) + song }

    /** Początki utworów w sekundach muzyki. */
    val starts = lengths.dropLast(1).runningFold(0.0) { at, seconds -> at + seconds + PAUSE_SECONDS }
    val seconds = music.size.toDouble() / SAMPLE_RATE

    /** To, co słyszy telefon od sekundy [from] muzyki, przy gramofonie grającym [speed] razy szybciej. */
    fun heard(from: Double, length: Double, speed: Double = 1.0, seed: Long = 1): FloatArray =
        (if (speed == 1.0) music.cut(from, length) else music.playedAt(speed, from, length))
            .throughSmallSpeaker(seed).mixedWith(surface(length, seed))
}

/** Szum i trzaski płyty z [seconds] sekund, 25-35 dB cichsze od muzyki. */
fun surface(seconds: Double, seed: Long = 1, level: Double = 0.003): FloatArray =
    noise((seconds * SAMPLE_RATE).toInt(), level, seed).withClicks(2.0, seed, 0.03)

/** Pokój przed opuszczeniem igły, dwa stuki i rowek początkowy. Razem [seconds] sekund, igła opada w połowie. */
fun needleDrop(seconds: Double, seed: Long = 1): FloatArray =
    (surface(seconds / 2, seed, 0.0003) + surface(seconds / 2, seed + 1)).also {
        it.thump(seconds / 2 - 0.2)
        it.thump(seconds / 2 + 0.5)
    }

/** Rowek końcowy: igła stuka raz na obrót, co 1,8 s. */
fun runOut(seconds: Double, seed: Long = 1): FloatArray = surface(seconds, seed).also {
    for (turn in 0 until ((seconds - 1) / 1.8).toInt()) it.thump(turn * 1.8 + 0.7, 0.1)
}

private fun FloatArray.thump(at: Double, seconds: Double = 0.3) {
    val rnd = Random(3)
    val from = (at * SAMPLE_RATE).toInt()
    for (i in 0 until (seconds * SAMPLE_RATE).toInt()) {
        val wave = sin(2 * PI * 70 * i / SAMPLE_RATE) + 0.5 * rnd.nextGaussian()
        this[from + i] += (0.4 * wave * exp(-4 * i / (seconds * SAMPLE_RATE))).toFloat()
    }
}

fun FloatArray.chunks(size: Int = CHUNK): Sequence<FloatArray> =
    indices.step(size).asSequence().map { copyOfRange(it, minOf(it + size, this.size)) }

fun FloatArray.mixedWith(other: FloatArray) = FloatArray(size) { this[it] + other[it] }
