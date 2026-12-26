package pl.winyl.spotify

import pl.winyl.core.SpotifyException
import pl.winyl.ui.Problem

fun SpotifyException.toProblem(): Problem = when (this) {
    is SpotifyException.NoNetwork -> Problem.NO_NETWORK
    is SpotifyException.LoginRequired -> Problem.LOGIN_REQUIRED
    is SpotifyException.PremiumRequired -> Problem.PREMIUM_REQUIRED
    is SpotifyException.DeviceUnavailable -> Problem.DEVICE_UNAVAILABLE
    is SpotifyException.RateLimited -> Problem.RATE_LIMITED
    is SpotifyException.QuotaExceeded -> Problem.QUOTA_EXCEEDED
    is SpotifyException.Http -> Problem.OTHER
}
