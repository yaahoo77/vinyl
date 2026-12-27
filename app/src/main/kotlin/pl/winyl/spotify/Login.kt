package pl.winyl.spotify

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.SharedPreferences
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import pl.winyl.core.SpotifyException
import pl.winyl.core.spotify.LoginFailed
import pl.winyl.core.spotify.PendingLogin
import pl.winyl.core.spotify.SpotifyAuth
import pl.winyl.ui.LoginUi
import pl.winyl.ui.Problem

class Login(
    private val auth: SpotifyAuth,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    isLoggedIn: Flow<Boolean>,
) {
    private data class Progress(val isFinishing: Boolean = false, val problem: Problem? = null)

    private val progress = MutableStateFlow(Progress())

    /** Nowa wersja może potrzebować zgód, o które poprzednia nie pytała; wtedy trzeba połączyć konto jeszcze raz. */
    private val hasAllScopes = MutableStateFlow(prefs.getString(SCOPES, null) == SpotifyAuth.SCOPES)
    private val isReady = combine(isLoggedIn, hasAllScopes) { loggedIn, hasAll -> loggedIn && hasAll }

    val state: Flow<LoginUi> = combine(isReady, progress) { loggedIn, progress ->
        LoginUi(loggedIn, progress.isFinishing, progress.problem.takeUnless { loggedIn })
    }

    /** Kolejne połączenia konta w trakcie działania aplikacji. */
    val connected: Flow<Unit> = isReady.distinctUntilChanged().drop(1).filter { it }.map {}

    fun start(context: Context) {
        val login = auth.newLogin()
        prefs.edit(commit = true) {
            putString(STATE, login.state)
            putString(VERIFIER, login.verifier)
        }
        progress.value = try {
            CustomTabsIntent.Builder().build().launchUrl(context, auth.authorizeUrl(login).toUri())
            Progress()
        } catch (_: ActivityNotFoundException) {
            Progress(problem = Problem.LoginFailed)
        }
    }

    /** [callbackUrl] może przysłać dowolna aplikacja, więc bez rozpoczętego logowania nic się nie dzieje. */
    fun finish(callbackUrl: String) {
        val login = pending() ?: return
        progress.value = Progress(isFinishing = true)
        scope.launch {
            val problem = try {
                auth.finishLogin(callbackUrl, login)
                prefs.edit {
                    clear()
                    putString(SCOPES, SpotifyAuth.SCOPES)
                }
                hasAllScopes.value = true
                null
            } catch (e: LoginFailed) {
                if (e.reason != LoginFailed.Reason.STATE_MISMATCH) forget()
                when (e.reason) {
                    LoginFailed.Reason.STATE_MISMATCH -> null
                    LoginFailed.Reason.DENIED -> Problem.LoginDenied
                    LoginFailed.Reason.REJECTED -> Problem.LoginFailed
                }
            } catch (e: SpotifyException) {
                e.toProblem()
            }
            progress.value = Progress(problem = problem)
        }
    }

    suspend fun logout() = auth.logout()

    private fun pending(): PendingLogin? {
        val state = prefs.getString(STATE, null) ?: return null
        return prefs.getString(VERIFIER, null)?.let { PendingLogin(state, it) }
    }

    private fun forget() = prefs.edit {
        remove(STATE)
        remove(VERIFIER)
    }

    private companion object {
        const val STATE = "state"
        const val VERIFIER = "verifier"
        const val SCOPES = "scopes"
    }
}
