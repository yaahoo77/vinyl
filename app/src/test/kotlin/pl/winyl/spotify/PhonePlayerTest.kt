package pl.winyl.spotify

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import pl.winyl.core.Track
import pl.winyl.playback.FakeLocalSpotify
import pl.winyl.playback.FakePlayer

@OptIn(ExperimentalCoroutinesApi::class)
class PhonePlayerTest {
    private val track = Track("t", "Utwór", 200_000)

    /** Telefon, na którym utwór jest o [lateMs] wcześniej, niż mówi serwer, dopóki [seekWorks] go nie przewinie. */
    private inner class Phone(private val scope: TestScope, var lateMs: Long, private val seekWorks: Boolean = true) {
        val api = FakePlayer({ scope.currentTime }, listOf(track))
        val local = FakeLocalSpotify(canWake = true)
        var isThisPhone = true
        val player = PhonePlayer(api, local) { isThisPhone }
        val seeks get() = local.calls.filter { it.startsWith("seek") }

        suspend fun startAt(positionMs: Long) {
            player.play("p", listOf("t"), positionMs)
            val startedAtMs = scope.currentTime
            local.onPlace = {
                val isMoved = seekWorks && seeks.isNotEmpty()
                LocalPlace("t", 200_000, positionMs + scope.currentTime - startedAtMs - if (isMoved) 0 else lateMs)
            }
        }
    }

    @Test
    fun `utwór zaczęty od zera jest przewijany od razu po starcie`() = runTest {
        val phone = Phone(this, lateMs = 90_000)
        phone.startAt(90_000)
        advanceTimeBy(1_000)
        assertEquals(91_000L, phone.player.state()!!.progressMs)
        assertEquals(listOf("seek 91000"), phone.seeks)
        advanceTimeBy(5_000)
        phone.player.state()
        assertEquals("dobrze ustawionego utworu już nie rusza", 1, phone.seeks.size)
    }

    @Test
    fun `nieudane przewinięcie jest ponawiane`() = runTest {
        val phone = Phone(this, lateMs = 90_000, seekWorks = false)
        phone.startAt(90_000)
        phone.player.state()
        assertEquals(listOf("seek 90000", "seek 90700", "seek 91400"), phone.seeks)
    }

    @Test
    fun `dobre miejsce, inny utwór i inne urządzenie zostają w spokoju`() = runTest {
        val good = Phone(this, lateMs = 500)
        good.startAt(90_000)
        good.player.state()
        assertEquals(0, good.seeks.size)

        val other = Phone(this, lateMs = 0)
        other.startAt(90_000)
        other.local.onPlace = { LocalPlace("inny", 100_000, 5_000) }
        other.player.state()
        assertEquals(0, other.seeks.size)

        val speaker = Phone(this, lateMs = 90_000).apply { isThisPhone = false }
        speaker.startAt(90_000)
        speaker.player.state()
        assertEquals(emptyList<String>(), speaker.local.calls)
    }

    @Test
    fun `użytkownik może sam przewinąć, zanim dowie się o tym serwer`() = runTest {
        val phone = Phone(this, lateMs = 0)
        phone.startAt(90_000)
        phone.player.state()
        phone.lateMs = 60_000
        phone.player.state()
        assertEquals("jeden odczyt to za mało", 0, phone.seeks.size)
        advanceTimeBy(5_000)
        phone.player.state()
        assertEquals(1, phone.seeks.size)
    }
}
