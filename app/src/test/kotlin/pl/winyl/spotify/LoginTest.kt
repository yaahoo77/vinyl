package pl.winyl.spotify

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import pl.winyl.core.spotify.SpotifyAuth
import pl.winyl.core.spotify.TokenStore
import pl.winyl.core.spotify.Tokens
import pl.winyl.ui.LoginUi
import pl.winyl.ui.Problem

@RunWith(AndroidJUnit4::class)
class LoginTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("login", Context.MODE_PRIVATE)

    // Port 1 odrzuca połączenia, więc wymiana kodu na tokeny kończy się brakiem sieci.
    private val auth = SpotifyAuth("client", NoTokens, accountsUrl = "http://127.0.0.1:1")

    private fun newLogin() = Login(auth, prefs, CoroutineScope(Dispatchers.Unconfined), flowOf(false))

    private fun startedState(login: Login): String {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        login.start(activity)
        val opened: Uri = shadowOf(activity).nextStartedActivity.data!!
        assertEquals("S256", opened.getQueryParameter("code_challenge_method"))
        return opened.getQueryParameter("state")!!
    }

    private fun Login.awaitProblem(): LoginUi = runBlocking { withTimeout(5_000) { state.first { it.problem != null } } }

    @Test
    fun `powrót działa po zabiciu procesu, bo rozpoczęte logowanie jest zapisane`() {
        val state = startedState(newLogin())
        val afterRestart = newLogin()
        afterRestart.finish("${SpotifyAuth.REDIRECT_URI}?code=abc&state=$state")
        // Doszło aż do wymiany kodu, czyli state i verifier zostały odczytane.
        assertEquals(Problem.NoNetwork, afterRestart.awaitProblem().problem)
    }

    @Test
    fun `konto połączone przed dodaniem nowych zgód trzeba połączyć ponownie`() = runBlocking {
        fun login() = Login(auth, prefs, CoroutineScope(Dispatchers.Unconfined), flowOf(true))
        assertFalse(login().state.first().isLoggedIn)
        prefs.edit().putString("scopes", SpotifyAuth.SCOPES).commit()
        assertTrue(login().state.first().isLoggedIn)
    }

    @Test
    fun `odmowa na stronie Spotify kończy logowanie`() {
        val login = newLogin()
        val state = startedState(login)
        login.finish("${SpotifyAuth.REDIRECT_URI}?error=access_denied&state=$state")
        assertEquals(Problem.LoginDenied, login.awaitProblem().problem)
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `obce przekierowanie nie przerywa trwającego logowania`() = runBlocking {
        val login = newLogin()
        startedState(login)
        login.finish("${SpotifyAuth.REDIRECT_URI}?code=abc&state=obcy")
        withTimeout(5_000) { login.state.first { !it.isFinishing && it.problem == null } }
        assertFalse(prefs.all.isEmpty())
    }

    @Test
    fun `przekierowanie bez rozpoczętego logowania jest pomijane`() = runBlocking {
        val login = newLogin()
        login.finish("${SpotifyAuth.REDIRECT_URI}?code=abc&state=x")
        assertEquals(LoginUi(isLoggedIn = false), login.state.first())
    }

    private object NoTokens : TokenStore {
        override fun load(): Tokens? = null
        override fun save(tokens: Tokens) = Unit
        override fun clear() = Unit
    }
}
