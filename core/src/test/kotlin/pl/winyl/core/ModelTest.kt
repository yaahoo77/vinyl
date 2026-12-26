package pl.winyl.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelTest {
    @Test
    fun `czas strony to suma utworow`() {
        val side = Side('A', listOf(Track("u1", "a", 1_000), Track("u2", "b", 2_500)))
        assertEquals(3_500, side.durationMs)
    }
}
