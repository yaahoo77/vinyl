package pl.winyl.core.listening

/** Co robi Spotify w chwili końca podawanej porcji dźwięku, według sesji odtwarzania. */
sealed interface SpotifyPlace {
    /** Nic nie gra: przed pierwszym rozpoznaniem, po naszej pauzie albo po końcu strony. */
    data object Silent : SpotifyPlace

    /** Polecenie jest w drodze i nie wiadomo jeszcze, czy coś słychać. */
    data object Changing : SpotifyPlace

    /** Użytkownik sam zatrzymał muzykę w aplikacji. Dopóki jej nie wznowi, nie wolno niczego puszczać. */
    data object Held : SpotifyPlace

    /** Gra strona [sideId], a jej miejsce przeliczone na czas nauki to [learnedMs]. */
    data class Playing(val sideId: Long, val learnedMs: Long) : SpotifyPlace
}

sealed interface FollowAction {
    /** Puść stronę [sideId] od [learnedMs] (czas nauki); igła była tam na końcu ostatniej porcji i jedzie dalej. */
    data class Play(val sideId: Long, val learnedMs: Long) : FollowAction
    data object Pause : FollowAction

    /** Długo nic nie gra: wyłączyć mikrofon i zakończyć sesję. */
    data object End : FollowAction
}

sealed interface FollowStatus {
    /** Płyta milczy, Spotify też. */
    data object Waiting : FollowStatus

    /** Płyta gra, ale nie wiadomo jeszcze która. */
    data object Recognizing : FollowStatus

    /** Strona jest pewna, ale miejsce nie. */
    data class SideOnly(val sideId: Long) : FollowStatus

    /** Gra płyta, której nie ma wśród nauczonych. */
    data object Unknown : FollowStatus

    /** Spotify gra razem z płytą. */
    data object Following : FollowStatus

    /** Spotify na chwilę milczy, żeby było słychać, czy płyta jeszcze gra. */
    data object Checking : FollowStatus
}
