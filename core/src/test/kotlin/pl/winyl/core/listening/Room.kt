package pl.winyl.core.listening

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.Track
import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.Fingerprinter
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.noise
import pl.winyl.core.audio.normalize
import pl.winyl.core.audio.playedAt
import pl.winyl.core.audio.throughSmallSpeaker
import pl.winyl.core.session.FakeSpotify
import pl.winyl.core.session.FakeTime
import pl.winyl.core.session.FakeVolumeMemory
import pl.winyl.core.session.Mode
import pl.winyl.core.session.PHONE
import pl.winyl.core.session.QUIET
import pl.winyl.core.session.Selection
import pl.winyl.core.session.SessionRunner
import pl.winyl.core.session.SessionState

/** Głośność muzyki z gramofonu w mikrofonie. Reszta poziomów jest podana względem niej. */
private const val VINYL_LEVEL = 0.05
private const val SURFACE_DB = -32.0

/** Aplikacja uznaje Spotify za ustalone dopiero po tym czasie od akcji. */
private const val APP_SETTLE_MS = 500L

/** Nauczona strona i to samo nagranie na Spotify. [shape] zmienia głośność albo kolejność fragmentów. */
class Record(val id: Long, vinyl: Vinyl, shape: (FloatArray) -> FloatArray = { it }) {
    private val source = shape(vinyl.music)
    val seconds = vinyl.seconds
    val starts = vinyl.starts
    val startsMs = vinyl.starts.map { (it * 1000).toLong() }

    /** Pauza należy do utworu, jak zwykle na Spotify. */
    val durationsMs = (startsMs + (seconds * 1000).toLong()).zipWithNext { from, to -> to - from }
    val side = Side('A', durationsMs.mapIndexed { i, ms -> Track("spotify:track:$id-$i", "$id-$i", ms) })
    val album = Album("$id", "spotify:album:$id", "Płyta $id", "Zespół", null, null, side.tracks)

    /** To samo nagranie z kolumn gramofonu i z głośnika telefonu. */
    val fromTurntable = source.throughSmallSpeaker(id + 1).also { normalize(it, VINYL_LEVEL) }
    val fromPhone by lazy { source.throughSmallSpeaker(id + 71).also { normalize(it, VINYL_LEVEL) } }

    val fingerprint by lazy {
        Fingerprinter().apply { add(fromTurntable.mixedWith(surfaceOf(fromTurntable.size, id + 5))) }.finish()
    }
}

private fun gain(db: Double) = 10.0.pow(db / 20).toFloat()

private fun surfaceOf(size: Int, seed: Long) =
    surface((size + 1.0) / SAMPLE_RATE, seed, VINYL_LEVEL * gain(SURFACE_DB)).copyOf(size)

/** Mowa: sylaby o wysokości głosu i kilku formantach, ze słowami i krótkimi oddechami. */
fun speech(seconds: Double, seed: Long): FloatArray {
    val rnd = Random(seed)
    val out = FloatArray((seconds * SAMPLE_RATE).toInt())
    var at = 0
    while (at < out.size) {
        val length = ((0.12 + 0.18 * rnd.nextDouble()) * SAMPLE_RATE).toInt()
        val pitch = 110 + 60 * rnd.nextDouble()
        val formants = listOf(350 to 450, 1000 to 1200, 2500 to 500)
            .map { (low, span) -> low + span * rnd.nextDouble() }
        for (i in 0 until minOf(length, out.size - at)) {
            val time = i.toDouble() / SAMPLE_RATE
            var sum = 0.0
            for (h in 1..25) {
                val weight = formants.maxOf { 1 / (1 + ((h * pitch - it) / 120).pow(2)) }
                sum += weight * sin(2 * PI * h * pitch * (1 + 0.1 * time) * time)
            }
            out[at + i] = (sum * sin(PI * i / length)).toFloat()
        }
        at += length + ((if (rnd.nextInt(8) == 0) 0.7 else 0.04) * SAMPLE_RATE).toInt()
    }
    normalize(out, 1.0)
    return out
}

/**
 * Pokój z gramofonem, telefonem i mikrofonem. Follower słyszy sumę płyty, szumów i echa, a echo gra dokładnie to,
 * co Spotify z prawdziwą sesją. Stan Spotify jest przeliczany tak, jak robi to aplikacja.
 *
 * [echoDb] to głośność Spotify względem płyty; null: słuchawki albo inny pokój.
 */
internal class Room(
    private val records: List<Record>,
    index: FingerprintIndex,
    private val echoDb: Double?,
    noiseDb: Double = -25.0,
    seed: Long = 1,
    /** Głośnik gra o tyle później, niż mówi Spotify. */
    private val outputDelayMs: Long = 400,
    private val chunk: Int = CHUNK,
) {
    class Event(val second: Double, val what: String) {
        override fun toString() = "%.1f %s".format(second, what)
    }

    private val rnd = Random(seed)
    private val time = FakeTime()
    private val startedAtMs = time.nowMs
    val spotify = FakeSpotify(time, records.flatMap { it.side.tracks })
    private val runner =
        SessionRunner(CoroutineScope(time + Job()), spotify, FakeVolumeMemory(), { time.nowMs }, time::sleep) { _, _ ->
        }
    val follower = Follower(index)

    private val roomNoise = noise(20 * SAMPLE_RATE, VINYL_LEVEL * gain(noiseDb), seed + 11)
    private val surface = surfaceOf(17 * SAMPLE_RATE, seed + 13)
    private val talk by lazy { speech(23.0, seed + 17) }

    /** Głośność rozmowy; null: nikt nie mówi. */
    var talkDb: Double? = null

    // Gramofon: null, gdy igła jest w górze.
    private var onTurntable: Record? = null
    private var needleSample = 0.0
    var speed = 1.0

    private var samples = 0L
    val second get() = samples.toDouble() / SAMPLE_RATE
    private var actionAtMs = -APP_SETTLE_MS
    private var isHeldByUser = false

    private val delayed = ArrayDeque<FloatArray>()
    private var echoSample = 0

    val actions = mutableListOf<Event>()
    val statuses = mutableListOf<Event>()

    /** Ile s grało Spotify. */
    var audibleSeconds = 0.0
        private set
    var isOver = false
        private set

    init {
        // Od wysłania do skutku mija połowa: 0,3-2 s.
        spotify.commandLatencyMs = { 600 + rnd.nextInt(3400).toLong() }
    }

    val needleSecond get() = needleSample / SAMPLE_RATE

    /** O ile sekund to, co słychać ze Spotify, wyprzedza igłę; null, gdy gra co innego albo nic. */
    val offset: Double?
        get() {
            val track = spotify.playing ?: return null
            val record = onTurntable ?: return null
            val at = record.side.tracks.indexOf(track).takeIf { it >= 0 } ?: return null
            return record.starts[at] + (spotify.progressMs - outputDelayMs) / 1000.0 - needleSecond
        }

    fun drop(record: Int, second: Double = 0.0) {
        onTurntable = records[record]
        needleSample = second * SAMPLE_RATE
    }

    fun lift() {
        onTurntable = null
    }

    fun skip(seconds: Double) {
        needleSample += seconds * SAMPLE_RATE
    }

    fun userPauses() {
        isHeldByUser = true
        runner.pause()
    }

    fun userResumes() {
        isHeldByUser = false
        runner.resume()
    }

    fun play(seconds: Double) {
        val end = second + seconds
        while (second < end && !isOver) step()
    }

    /** Słucha, dopóki nie zajdzie [event]; zwraca, ile s to trwało, a po [limit] s null. */
    fun until(limit: Double, event: Room.() -> Boolean): Double? {
        val from = second
        while (second < from + limit && !isOver) {
            step()
            if (event()) return second - from
        }
        return null
    }

    private fun step() {
        val heard = roomNoise.at(samples, chunk)
        onTurntable?.let { record ->
            heard += surface.at(samples, chunk)
            val from = needleSample.toInt()
            if (speed != 1.0) {
                heard += record.fromTurntable.playedAt(speed, needleSample / SAMPLE_RATE, (chunk + 0.5) / SAMPLE_RATE)
            } else {
                for (i in 0 until chunk) heard[i] += record.fromTurntable.getOrElse(from + i) { 0f }
            }
            needleSample += chunk * speed
        }
        talkDb?.let { heard += talk.at(samples, chunk, VINYL_LEVEL.toFloat() * gain(it)) }
        delayed += echo()
        if (delayed.size > outputDelayMs * SAMPLE_RATE / 1000 / chunk) heard += delayed.removeFirst()

        samples += chunk
        time.advance(startedAtMs + samples * 1000 / SAMPLE_RATE - time.nowMs)
        if (spotify.isPlaying) audibleSeconds += chunk.toDouble() / SAMPLE_RATE
        val action = follower.add(heard, place())
        if (action != null) perform(action)
        val status = follower.status.toString()
        if (statuses.lastOrNull()?.what != status) statuses += Event(second, status)
    }

    private fun echo(): FloatArray {
        val out = FloatArray(chunk)
        val track = spotify.playing
        if (echoDb == null || track == null) return out
        val record = records.first { track in it.side.tracks }
        val startMs = record.startsMs[record.side.tracks.indexOf(track)]
        val at = ((startMs + spotify.progressMs) * SAMPLE_RATE / 1000).toInt()
        // Zegar Spotify ma dokładność 1 ms, a przeskok o kilka próbek co porcję trzeszczałby.
        if (abs(at - echoSample) > SAMPLE_RATE / 50) echoSample = at
        for (i in out.indices) out[i] = record.fromPhone.getOrElse(echoSample + i) { 0f } * gain(echoDb)
        echoSample += chunk
        return out
    }

    private fun place(): SpotifyPlace {
        if (!runner.isSettled.value || time.nowMs < actionAtMs + APP_SETTLE_MS) return SpotifyPlace.Changing
        val state = runner.state.value as? SessionState.Active ?: return SpotifyPlace.Silent
        return when (state.mode) {
            Mode.STARTING -> SpotifyPlace.Changing
            Mode.PAUSED -> if (isHeldByUser) SpotifyPlace.Held else SpotifyPlace.Silent
            Mode.PLAYING -> {
                val record = records.first { it.side == state.selection.side }
                val place = state.positionAt(time.nowMs)
                SpotifyPlace.Playing(record.id, lessonPlace(place, record.startsMs, record.durationsMs))
            }
        }
    }

    private fun perform(action: FollowAction) {
        check(action !is FollowAction.Play || !spotify.isPlaying) { "Play z tego, co mogło być echem: $this" }
        check(!isHeldByUser || action == FollowAction.End) { "Użytkownik zatrzymał muzykę: $this" }
        actions += Event(second, action.toString())
        actionAtMs = time.nowMs
        when (action) {
            FollowAction.Pause -> runner.pause()
            FollowAction.End -> {
                runner.end()
                isOver = true
            }
            is FollowAction.Play -> {
                val record = records.first { it.id == action.sideId }
                val place = placeOnSide(action.learnedMs, record.startsMs, record.durationsMs)
                val selection = Selection(record.album, listOf(record.side), 0, PHONE)
                runner.start(selection, QUIET, place.trackIndex, place.positionMs, movingSinceMs = time.nowMs)
            }
        }
    }

    override fun toString() = "echo $echoDb dB, $second s, $actions, $statuses"

    private fun FloatArray.at(from: Long, count: Int, gain: Float = 1f) =
        FloatArray(count) { this[((from + it) % size).toInt()] * gain }

    private operator fun FloatArray.plusAssign(other: FloatArray) {
        for (i in indices) this[i] += other[i]
    }
}
