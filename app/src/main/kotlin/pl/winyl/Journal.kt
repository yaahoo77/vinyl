package pl.winyl

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Co aplikacja kazała Spotify i co usłyszała w odpowiedzi. Na telefonie użytkownika nie ma jak podejrzeć błędu,
 * więc dziennik da się skopiować z Ustawień. Nie trafiają tu tokeny ani dźwięk i nic nie jest zapisywane na dysku.
 */
object Journal {
    private const val MAX_LINES = 400
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(line: String) {
        if (lines.size == MAX_LINES) lines.removeFirst()
        lines += "${LocalTime.now().format(time)} $line"
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")
}
