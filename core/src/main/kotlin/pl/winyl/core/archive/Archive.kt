package pl.winyl.core.archive

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.core.audio.Fingerprint
import pl.winyl.core.audio.Gap
import pl.winyl.core.listening.LearnedSide
import pl.winyl.core.session.SidePlan

/** Odsłuch strony. Po zmianie podziału [side] może być literą, której płyta już nie ma. */
class ArchivedPlay(val side: Char, val atMs: Long)

class ArchivedSide(val letter: Char, val learnedAtMs: Long, val side: LearnedSide)

/** [letters]: litera strony każdego utworu albumu, jak w [SidePlan]. */
class ArchivedRecord(
    val album: Album,
    val letters: List<Char>,
    val addedAtMs: Long,
    val plays: List<ArchivedPlay>,
    val learned: List<ArchivedSide>,
)

class ArchiveDamaged(message: String, cause: Throwable? = null) : IOException(message, cause)

private const val VERSION = 1
private const val HEADER = "winyl.json"

/** Ostatni plik w ZIP-ie. Bez niego kopia ucięta między albumami wyglądałaby na mniejszą, ale całą. */
private const val END = "koniec.json"

// Kopia może pochodzić od kogokolwiek, więc nic nie trafia do pamięci bez limitu. Zwykły album ma kilka KB opisu
// i ok. 0,6 MB odcisku na stronę.
private const val MAX_RECORDS = 10_000
private const val MAX_JSON_BYTES = 1 shl 20
private const val MAX_ALBUM_PRINT_BYTES = 24 shl 20

// Baza na telefonie nie odczyta wiersza powyżej 2 MB. Zwykła strona osiągnęłaby 1,5 MB dopiero po ok. 55 minutach.
private const val MAX_SIDE_PRINT_BYTES = 3 shl 19
private const val MAX_GAPS = 2_000
private const val MAX_TIME_MS = 6 * 3_600_000L

private const val PAIR_BYTES = 2 * Int.SIZE_BYTES

/**
 * Zapisuje kopię kolekcji: ZIP z opisem każdego albumu w JSON i odciskami jego stron w osobnych plikach.
 * Kopia jest cała dopiero po [close]. Danych, których [readArchive] by nie przyjęło, [add] nie zapisuje i rzuca
 * [IllegalArgumentException].
 */
class ArchiveWriter(out: OutputStream) : Closeable {
    private val zip = ZipOutputStream(out)
    private var records = 0

    init {
        write(HEADER, buildJsonObject { put("version", VERSION) }.toBytes())
    }

    fun add(record: ArchivedRecord) {
        require(records < MAX_RECORDS) { "Za dużo albumów" }
        record.requireConsistent()
        val description = record.toJson().toBytes()
        require(description.size <= MAX_JSON_BYTES) { "Za długi opis albumu ${record.album.id}" }
        val prints = record.learned.map { it.side.fingerprint.hashes.size.toLong() * PAIR_BYTES }
        require(prints.sum() <= MAX_ALBUM_PRINT_BYTES) { "Za duże odciski albumu ${record.album.id}" }

        records++
        write(descriptionName(records), description)
        for (learned in record.learned) write(printName(records, learned.letter), learned.side.fingerprint.toBytes())
    }

    override fun close() {
        write(END, buildJsonObject { put("records", records) }.toBytes())
        zip.close()
    }

    private fun write(name: String, content: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }
}

/**
 * Czyta kopię po jednym albumie, dopiero gdy ktoś o niego poprosi; wynik można przejść tylko raz. Uszkodzenie bywa
 * widoczne dopiero na końcu pliku, więc po [ArchiveDamaged] trzeba odrzucić także albumy odebrane wcześniej.
 * Strumienia nie zamyka, a błędy jego odczytu przepuszcza bez zmian.
 */
fun readArchive(input: InputStream): Sequence<ArchivedRecord> = sequence {
    val reader = ArchiveReader(input)
    while (true) yield(reader.next() ?: break)
}.constrainOnce()

private class ArchiveReader(input: InputStream) {
    private val source = TailInputStream(input)
    private val zip = ZipInputStream(source)
    private val albumIds = HashSet<String>()
    private var isHeaderRead = false

    /** Null po ostatnim albumie całej kopii. */
    fun next(): ArchivedRecord? =
        try {
            if (!isHeaderRead) readHeader()
            readRecord()
        } catch (e: ZipException) {
            throw ArchiveDamaged("Uszkodzony ZIP", e)
        } catch (e: EOFException) {
            throw ArchiveDamaged("Ucięty plik", e)
        } catch (e: RuntimeException) {
            throw ArchiveDamaged("Niespójne dane", e)
        } catch (e: StackOverflowError) {
            // Parser JSON schodzi w zagnieżdżone tablice rekurencyjnie.
            throw ArchiveDamaged("Niespójne dane", e)
        }

    private fun readHeader() {
        if (zip.nextEntry?.name != HEADER) throw ArchiveDamaged("To nie jest kopia kolekcji")
        val version = readJson().getValue("version").jsonPrimitive.int
        if (version != VERSION) throw ArchiveDamaged("Nieznana wersja kopii: $version")
        isHeaderRead = true
    }

    private fun readRecord(): ArchivedRecord? {
        val name = (zip.nextEntry ?: throw EOFException()).name
        if (name == END) {
            require(readJson().getValue("records").jsonPrimitive.int == albumIds.size)
            if (zip.nextEntry != null || !source.endsWithZipDirectory()) throw ArchiveDamaged("Uszkodzony koniec pliku")
            return null
        }
        require(albumIds.size < MAX_RECORDS)
        val number = albumIds.size + 1
        require(name == descriptionName(number))
        var printBytesLeft = MAX_ALBUM_PRINT_BYTES
        val record = readJson().toRecord { letter ->
            require(zip.nextEntry?.name == printName(number, letter))
            readEntry(minOf(printBytesLeft, MAX_SIDE_PRINT_BYTES)).also { printBytesLeft -= it.size }.toFingerprint()
        }
        record.requireConsistent()
        require(albumIds.add(record.album.id))
        return record
    }

    private fun readJson(): JsonObject = Json.parseToJsonElement(readEntry(MAX_JSON_BYTES).decodeToString()).jsonObject

    /** Rozmiary podane w ZIP-ie mogą kłamać, więc liczą się tylko rozpakowane bajty. */
    private fun readEntry(maxBytes: Int): ByteArray {
        val content = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val count = zip.read(buffer)
            if (count < 0) return content.toByteArray()
            require(content.size() + count <= maxBytes)
            content.write(buffer, 0, count)
        }
    }
}

/** Pamięta ostatnie bajty strumienia, bo [ZipInputStream] nie zauważa, że plik urywa się w końcowym spisie treści. */
private class TailInputStream(input: InputStream) : FilterInputStream(input) {
    private val tail = ByteArray(22)

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = super.read(buffer, offset, length)
        if (count <= 0) return count
        val kept = minOf(count, tail.size)
        tail.copyInto(tail, 0, kept)
        buffer.copyInto(tail, tail.size - kept, offset + count - kept, offset + count)
        return count
    }

    /** ZIP bez komentarza kończy się 22-bajtowym rekordem o stałym początku. Doczytuje strumień do końca. */
    fun endsWithZipDirectory(): Boolean {
        val buffer = ByteArray(1 shl 16)
        while (read(buffer) >= 0) Unit
        return tail.decodeToString(0, 4) == "PK\u0005\u0006"
    }
}

private fun descriptionName(number: Int) = "$number/album.json"

private fun printName(number: Int, letter: Char) = "$number/$letter.odcisk"

/** Te same zasady przy zapisie i odczycie, żeby nie dało się zrobić kopii, której potem nie da się wczytać. */
private fun ArchivedRecord.requireConsistent() {
    // Identyfikator trafia do adresów ekranów i Spotify, więc nie może zawierać np. ukośnika.
    require(album.id.isNotEmpty() && album.id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) { "Zły album" }
    require(album.tracks.isNotEmpty()) { "Album bez utworów" }
    require(album.tracks.all { it.durationMs in 1..MAX_TIME_MS }) { "Złe długości utworów" }
    require(letters.all { it in 'A'..'Z' } && plays.all { it.side in 'A'..'Z' }) { "Zła litera strony" }
    val sides = SidePlan(album.tracks, letters).sides
    require(learned.distinctBy { it.letter }.size == learned.size) { "Strona nauczona dwa razy" }
    for (archived in learned) {
        val side = requireNotNull(sides.find { it.letter == archived.letter }) { "Nauczona strona, której nie ma" }
        with(archived.side) {
            require(trackStartsMs.size == side.tracks.size && trackStartsMs.isOrderedTime(fromMs = -MAX_TIME_MS)) { "Złe początki utworów" }
            val gapEdges = gaps.flatMap { listOf(it.startMs, it.endMs) }
            require(gaps.size <= MAX_GAPS && gapEdges.isOrderedTime()) { "Złe przerwy" }
            require(fingerprint.hashes.size <= MAX_SIDE_PRINT_BYTES / PAIR_BYTES) { "Za duży odcisk" }
            require(fingerprint.isUsable()) { "Zły odcisk" }
        }
    }
}

/** Początki utworów bywają ujemne: nauka mogła zacząć się w środku pierwszego. */
private fun List<Long>.isOrderedTime(fromMs: Long = 0) = all { it in fromMs..MAX_TIME_MS } && zipWithNext().all { (a, b) -> a <= b }

/** Rozpoznawanie przechodzi hashe po kolei i zajmuje pamięć proporcjonalną do największej ramki. */
private fun Fingerprint.isUsable() = (1 until hashes.size).all { hashes[it - 1] <= hashes[it] } &&
    frames.all { it >= 0 && Fingerprint.frameToMs(it) <= MAX_TIME_MS }

private fun Fingerprint.toBytes(): ByteArray {
    val bytes = ByteBuffer.allocate(hashes.size * PAIR_BYTES)
    bytes.asIntBuffer().put(hashes).put(frames)
    return bytes.array()
}

private fun ByteArray.toFingerprint(): Fingerprint {
    require(size % PAIR_BYTES == 0)
    val hashes = IntArray(size / PAIR_BYTES)
    val frames = IntArray(size / PAIR_BYTES)
    ByteBuffer.wrap(this).asIntBuffer().get(hashes).get(frames)
    return Fingerprint(hashes, frames)
}

private fun JsonObject.toBytes() = toString().encodeToByteArray()

private fun ArchivedRecord.toJson() = buildJsonObject {
    put("id", album.id)
    put("uri", album.uri)
    put("title", album.title)
    put("artist", album.artist)
    put("year", album.year)
    put("coverUrl", album.coverUrl)
    put("addedAtMs", addedAtMs)
    putJsonArray("tracks") {
        for ((track, letter) in album.tracks zip letters) addJsonObject {
            put("side", letter.toString())
            put("uri", track.uri)
            put("title", track.title)
            put("durationMs", track.durationMs)
        }
    }
    putJsonArray("plays") {
        for (play in plays) addJsonObject {
            put("side", play.side.toString())
            put("atMs", play.atMs)
        }
    }
    putJsonArray("learned") {
        for (learned in learned) addJsonObject {
            put("side", learned.letter.toString())
            put("learnedAtMs", learned.learnedAtMs)
            putJsonArray("trackStartsMs") { learned.side.trackStartsMs.forEach { add(it) } }
            putJsonArray("gapsMs") {
                for (gap in learned.side.gaps) {
                    add(gap.startMs)
                    add(gap.endMs)
                }
            }
        }
    }
}

private fun JsonObject.toRecord(readPrint: (letter: Char) -> Fingerprint): ArchivedRecord {
    val tracks = objects("tracks")
    return ArchivedRecord(
        album = Album(
            id = text("id"),
            uri = text("uri"),
            title = text("title"),
            artist = text("artist"),
            year = textOrNull("year"),
            coverUrl = textOrNull("coverUrl"),
            tracks = tracks.map { Track(it.text("uri"), it.text("title"), it.number("durationMs")) },
        ),
        letters = tracks.map { it.letter() },
        addedAtMs = number("addedAtMs"),
        plays = objects("plays").map { ArchivedPlay(it.letter(), it.number("atMs")) },
        learned = objects("learned").map {
            val gaps = it.numbers("gapsMs").chunked(2) { (start, end) -> Gap(start, end) }
            val side = LearnedSide(readPrint(it.letter()), gaps, it.numbers("trackStartsMs"))
            ArchivedSide(it.letter(), it.number("learnedAtMs"), side)
        },
    )
}

private fun JsonObject.objects(name: String): List<JsonObject> = getValue(name).jsonArray.map { it.jsonObject }

private fun JsonObject.numbers(name: String): List<Long> = getValue(name).jsonArray.map { it.jsonPrimitive.long }

private fun JsonObject.number(name: String): Long = getValue(name).jsonPrimitive.long

private fun JsonObject.letter(): Char = text("side").single()

private fun JsonObject.text(name: String): String = requireNotNull(textOrNull(name))

private fun JsonObject.textOrNull(name: String): String? {
    val value: JsonPrimitive = getValue(name).jsonPrimitive
    require(value.isString || value is JsonNull)
    return if (value is JsonNull) null else value.content
}
