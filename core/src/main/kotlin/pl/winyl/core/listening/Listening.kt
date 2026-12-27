package pl.winyl.core.listening

import pl.winyl.core.audio.Fingerprint
import pl.winyl.core.audio.Gap

/** Nauczona strona. Wszystkie czasy są w ms od początku nauki; [trackStartsMs] ma jeden wpis na utwór. */
class LearnedSide(val fingerprint: Fingerprint, val gaps: List<Gap>, val trackStartsMs: List<Long>)

/** [heardMs]: ile muzyki już było, licząc od jej początku; 0, dopóki igła nie zacznie grać. */
data class LearningProgress(val heardMs: Long, val isSilent: Boolean)

sealed interface LearningResult {
    class Learned(val side: LearnedSide) : LearningResult

    /** Muzyka skończyła się dużo wcześniej, niż powinna. Takiej strony nie zapisujemy. */
    data class Interrupted(val heardMs: Long) : LearningResult
    data object NothingHeard : LearningResult
}

sealed interface Recognition {
    /** Jeszcze nie słychać muzyki. */
    data object Waiting : Recognition

    /** Muzyka gra, ale wynik nie jest jeszcze pewny. */
    data object Listening : Recognition

    /**
     * [positionMs]: miejsce igły na końcu ostatniej porcji dźwięku, w czasie nauki. [speedRatio]: ile ms nauki mija
     * teraz w 1 ms. Wynik końcowy.
     */
    data class Found(val sideId: Long, val positionMs: Long, val speedRatio: Float) : Recognition

    /** Strona jest pewna, ale miejsce nie, np. powtarza się refren. Wynik końcowy. */
    data class SideOnly(val sideId: Long) : Recognition

    /** Muzyka gra, ale to żadna z nauczonych stron. Wynik końcowy. */
    data object Unknown : Recognition

    /** Przez długi czas nic nie zagrało. Wynik końcowy. */
    data object NothingHeard : Recognition
}
