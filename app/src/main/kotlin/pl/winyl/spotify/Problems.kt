package pl.winyl.spotify

import pl.winyl.core.SpotifyException
import pl.winyl.ui.Problem

fun SpotifyException.toProblem(): Problem = when (this) {
    is SpotifyException.NoNetwork -> Problem.NoNetwork
    is SpotifyException.LoginRequired -> Problem.LoginRequired
    is SpotifyException.PremiumRequired -> Problem.PremiumRequired
    is SpotifyException.DeviceUnavailable -> Problem.DeviceUnavailable
    is SpotifyException.RateLimited -> Problem.RateLimited
    is SpotifyException.QuotaExceeded -> Problem.QuotaExceeded
    is SpotifyException.Http ->
        Problem.Other(listOfNotNull(message?.removePrefix("Spotify: ")?.trim(), reason).joinToString(", "))
}
