package pl.winyl.core.archive

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.core.audio.Fingerprint
import pl.winyl.core.audio.Gap
import pl.winyl.core.listening.LearnedSide

class ArchiveTest {
    private fun album(id: String, trackCount: Int, year: String? = "1973") = Album(
        id, "spotify:album:$id", "Zażółć „$id”\n", "Zespół & Co. 🎸", year, year?.let { "https://okladki/$id" },
        List(trackCount) { Track("spotify:track:$id$it", "Utwór ${it + 1}", 200_000L + it) },
    )

    private fun print(pairs: Int, seed: Long): Fingerprint {
        val random = Random(seed)
        val hashes = IntArray(pairs) { random.nextInt(1 shl 22) }.sortedArray()
        return Fingerprint(hashes, IntArray(pairs) { random.nextInt(32_000) })
    }

    private fun learned(letter: Char, trackCount: Int, pairs: Int = 20): ArchivedSide {
        val gaps = listOf(Gap(0, 7_000), Gap(200_000, 203_000))
        val side = LearnedSide(print(pairs, letter.code.toLong()), gaps, List(trackCount) { 7_000 + it * 200_000L })
        return ArchivedSide(letter, 1_700_000_000_000 + letter.code, side)
    }

    private val collection = listOf(
        ArchivedRecord(
            album("a", 5), "AABBB".toList(), 1_600_000_000_000,
            // Strony D już nie ma: podział zmienił się po tym odsłuchu.
            listOf(ArchivedPlay('B', 3), ArchivedPlay('D', 1)), listOf(learned('A', 2), learned('B', 3)),
        ),
        ArchivedRecord(album("b", 1, year = null), listOf('A'), 5, emptyList(), emptyList()),
        ArchivedRecord(album("c", 3), "BAA".toList(), 6, emptyList(), listOf(learned('A', 2, pairs = 0))),
    )

    private fun written(records: List<ArchivedRecord>): ByteArray =
        ByteArrayOutputStream().also { out -> ArchiveWriter(out).use { records.forEach(it::add) } }.toByteArray()

    private fun ByteArray.read() = readArchive(ByteArrayInputStream(this)).toList()

    private fun contents(records: List<ArchivedRecord>) = records.map { record ->
        listOf(record.album, record.letters, record.addedAtMs, record.plays.map { it.side to it.atMs }) +
            record.learned.map {
                val print = it.side.fingerprint
                val times = listOf(it.learnedAtMs, it.side.gaps, it.side.trackStartsMs)
                listOf(it.letter, times, print.hashes.asList(), print.frames.asList())
            }
    }

    private fun assertDamaged(label: String, archive: ByteArray) {
        try {
            archive.read()
        } catch (_: ArchiveDamaged) {
            return
        }
        fail("$label: przyjęty bez błędu")
    }

    private fun unzipped(archive: ByteArray): LinkedHashMap<String, ByteArray> {
        val zip = ZipInputStream(ByteArrayInputStream(archive))
        return generateSequence { zip.nextEntry }.associateTo(LinkedHashMap()) { it.name to zip.readBytes() }
    }

    private fun zipped(files: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
            }
        }
    }.toByteArray()

    /** Poprawny ZIP z jednym plikiem zmienionym w środku, bo suma kontrolna wykryłaby zmianę samych bajtów. */
    private fun forged(name: String, change: (ByteArray) -> ByteArray): ByteArray {
        val files = unzipped(written(collection))
        files[name] = change(files.getValue(name))
        return zipped(files)
    }

    private fun forged(from: String, to: String, name: String = "1/album.json"): ByteArray = forged(name) {
        val text = it.decodeToString()
        check(from in text) { text }
        text.replaceFirst(from, to).encodeToByteArray()
    }

    @Test
    fun `kopia wraca taka sama`() {
        assertEquals(contents(collection), contents(written(collection).read()))
        assertEquals(emptyList<ArchivedRecord>(), written(emptyList()).read())
        assertEquals(contents(collection), contents(zipped(unzipped(written(collection))).read()))
    }

    @Test
    fun `albumy sa czytane po jednym i tylko raz`() {
        val side = learned('A', 2, pairs = 40_000)
        val big = List(20) { ArchivedRecord(album("p$it", 2), listOf('A', 'A'), 1, emptyList(), listOf(side)) }
        val archive = written(big)
        val input = ByteArrayInputStream(archive)
        val records = readArchive(input)
        assertEquals("nic przed pierwszym pobraniem", archive.size, input.available())
        val iterator = records.iterator()
        for (number in 1..big.size) {
            iterator.next()
            assertTrue("album $number", archive.size - input.available() < (number + 1) * archive.size / big.size)
        }
        assertTrue(!iterator.hasNext())
        assertThrows(IllegalStateException::class.java) { records.iterator() }
    }

    @Test
    fun `kopia ucieta w dowolnym miejscu jest uszkodzona`() {
        val archive = written(collection)
        for (size in archive.indices) assertDamaged("$size z ${archive.size} bajtów", archive.copyOf(size))
    }

    @Test
    fun `zmienione bajty nigdy nie daja innych danych ani innego wyjatku`() {
        val archive = written(collection)
        val expected = contents(collection)
        var damaged = 0
        repeat(20_000) { seed ->
            val random = Random(seed.toLong())
            val changed = archive.copyOf()
            repeat(1 + random.nextInt(4)) { changed[random.nextInt(changed.size)] = random.nextInt(256).toByte() }
            try {
                assertEquals("ziarno $seed", expected, contents(changed.read()))
            } catch (_: ArchiveDamaged) {
                damaged++
            }
        }
        // Reszta trafiła w daty plików i w spis treści, którego nie czytamy.
        assertTrue("$damaged", damaged > 10_000)
    }

    @Test
    fun `cudze pliki i nowsza wersja sa odrzucane`() {
        assertDamaged("pusty", ByteArray(0))
        assertDamaged("tekst", "to nie jest zip".toByteArray())
        assertDamaged("pusty ZIP", zipped(emptyMap()))
        assertDamaged("obcy ZIP", zipped(mapOf("zdjecie.jpg" to ByteArray(1000))))
        assertDamaged("bez nagłówka", zipped(unzipped(written(collection)) - "winyl.json"))
        assertDamaged("nowsza wersja", forged("1", "2", "winyl.json"))
        assertDamaged("bez wersji", forged("version", "wersja", "winyl.json"))
        for (seed in 0L..200) assertDamaged("śmieci", ByteArray(500).also(Random(seed)::nextBytes))
    }

    @Test
    fun `brakujace i nadmiarowe pliki sa odrzucane`() {
        val files = unzipped(written(collection))
        for (name in files.keys) assertDamaged("bez $name", zipped(files - name))
        assertDamaged("plik po końcu", zipped(files + ("4/album.json" to files.getValue("2/album.json"))))
        assertDamaged("zła liczba albumów", forged("3", "2", "koniec.json"))
        assertDamaged("ten sam album dwa razy", forged("2/album.json") { files.getValue("3/album.json") })
    }

    @Test
    fun `niespojne dane sa odrzucane`() {
        assertDamaged("litery od B", forged(""""side":"A"""", """"side":"B"""", "2/album.json"))
        assertDamaged("przeskok liter", forged(""""side":"B"""", """"side":"C"""", "3/album.json"))
        assertDamaged("litera spoza A-Z", forged(""""side":"D"""", """"side":"é""""))
        assertDamaged("dwie litery", forged(""""side":"D"""", """"side":"DD""""))
        assertDamaged("za mało początków", forged("[7000,207000]", "[7000]"))
        assertDamaged("początki nie po kolei", forged("[7000,207000]", "[7000,6999]"))
        assertDamaged("początek długo przed stroną", forged("[7000,207000]", "[-99999999999,207000]"))
        assertDamaged("początek poza stroną", forged("[7000,207000]", "[7000,99999999999]"))
        assertDamaged("przerwa bez końca", forged("[0,7000,200000,203000]", "[0,7000,200000]"))
        assertDamaged("przerwa na odwrót", forged("[0,7000,200000,203000]", "[7000,0,200000,203000]"))
        assertDamaged("utwór bez długości", forged(""""durationMs":200000""", """"durationMs":0"""))
        assertDamaged("liczba jako tekst", forged(""""durationMs":200000""", """"durationMs":"dużo""""))
        assertDamaged("tytuł null", forged(""""title":"Utwór 1"""", """"title":null"""))
        assertDamaged("bez wykonawcy", forged(""""artist"""", """"wykonawca""""))
        assertDamaged("bez utworów", forged("2/album.json") {
            it.decodeToString().replace(Regex("\"tracks\":\\[.*?]"), "\"tracks\":[]").encodeToByteArray()
        })
        assertDamaged("nie JSON", forged("2/album.json") { "[1,2".toByteArray() })
        assertDamaged("tablica zamiast obiektu", forged("2/album.json") { "[1,2]".toByteArray() })
    }

    @Test
    fun `odcisk, ktorego rozpoznawanie nie przyjmie, jest odrzucany`() {
        fun ints(vararg values: Int) =
            ByteBuffer.allocate(values.size * 4).also { it.asIntBuffer().put(values) }.array()
        fun print(content: ByteArray) = forged("1/A.odcisk") { content }

        assertEquals(3, print(ints(5, 5, 9, 700, 1, 2)).read().size)
        assertDamaged("nieposortowany", print(ints(5, 9, 5, 1, 2, 3)))
        assertDamaged("ujemna ramka", print(ints(5, 9, 1, -1)))
        assertDamaged("ramka po wielu dniach", print(ints(5, 9, 1, Int.MAX_VALUE)))
        assertDamaged("nieparzysta liczba", print(ints(5, 9, 1)))
        assertDamaged("urwana liczba", print(ByteArray(15)))
    }

    @Test
    fun `spreparowane rozmiary nie zjadaja pamieci`() {
        // Same zera pakują się tysiąc razy, więc te pliki mają po kilkaset KB.
        assertDamaged("wielki odcisk", forged("1/A.odcisk") { ByteArray(200 shl 20) })
        assertDamaged("wielki opis", forged("1/album.json") { ByteArray(50 shl 20) { ' '.code.toByte() } })
        assertDamaged("głębokie tablice", forged("1/album.json") { ByteArray(1 shl 20) { '['.code.toByte() } })
        val gaps = List(20_000) { it }.joinToString(",", "[", "]")
        assertDamaged("wielka liczba przerw", forged("[0,7000,200000,203000]", gaps))
    }

    @Test
    fun `blad samego odczytu nie udaje uszkodzonej kopii`() {
        val broken = IOException("pendrive wyjęty")
        val archive = written(collection)
        val input = object : InputStream() {
            var position = 0
            override fun read(): Int {
                if (position == archive.size / 2) throw broken
                return archive[position++].toInt() and 0xFF
            }
        }
        assertSame(broken, assertThrows(IOException::class.java) { readArchive(input).toList() })
    }

    @Test
    fun `zapis odmawia danych, ktorych nie daloby sie wczytac`() {
        val good = collection[0]
        fun assertRefused(record: ArchivedRecord) {
            ArchiveWriter(ByteArrayOutputStream()).use { writer ->
                assertThrows(IllegalArgumentException::class.java) { writer.add(record) }
            }
        }
        assertRefused(ArchivedRecord(good.album, "AABB".toList(), 0, emptyList(), emptyList()))
        assertRefused(ArchivedRecord(good.album, "BBCCC".toList(), 0, emptyList(), emptyList()))
        assertRefused(ArchivedRecord(good.album, good.letters, 0, emptyList(), listOf(learned('A', 3))))
        assertRefused(ArchivedRecord(good.album, good.letters, 0, emptyList(), listOf(learned('C', 2))))
        val tooManyPlays = List(40_000) { ArchivedPlay('A', it + 1_000_000_000_000) }
        assertRefused(ArchivedRecord(good.album, good.letters, 0, tooManyPlays, emptyList()))
    }
}
