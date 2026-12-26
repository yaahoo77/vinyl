package pl.winyl.spotify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStoreException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.winyl.core.spotify.Tokens

/** Prawdziwego Android Keystore nie ma poza telefonem, dlatego klucz jest tu programowy. */
@RunWith(AndroidJUnit4::class)
class EncryptedTokenStoreTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("tokens", Context.MODE_PRIVATE)
    private val tokens = Tokens("dostep-123", "odswiezanie-456", 789L)

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `tokeny przeżywają restart i nie leżą na dysku jawnie`() {
        val key = newKey()
        EncryptedTokenStore(prefs) { key }.save(tokens)

        val stored = prefs.all.values.joinToString()
        assertFalse(stored.contains("dostep") || stored.contains("odswiezanie"))
        val restarted = EncryptedTokenStore(prefs) { key }
        assertTrue(restarted.isLoggedIn.value)
        assertEquals(tokens, restarted.load())
    }

    @Test
    fun `każdy zapis ma inny wektor początkowy`() {
        val key = newKey()
        val store = EncryptedTokenStore(prefs) { key }
        store.save(tokens)
        val first = prefs.all.values.toList()
        store.save(tokens)
        assertFalse(first == prefs.all.values.toList())
    }

    @Test
    fun `zmieniony klucz oznacza brak logowania, a nie awarię`() {
        EncryptedTokenStore(prefs) { newKey() }.save(tokens)
        val restarted = EncryptedTokenStore(prefs) { newKey() }
        assertNull(restarted.load())
        assertFalse(restarted.isLoggedIn.value)
    }

    @Test
    fun `bez działającego Keystore sesja trwa do restartu`() {
        val store = EncryptedTokenStore(prefs) { throw KeyStoreException() }
        store.save(tokens)
        assertEquals(tokens, store.load())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `wylogowanie kasuje tokeny`() {
        val key = newKey()
        val store = EncryptedTokenStore(prefs) { key }
        store.save(tokens)
        store.clear()
        assertNull(store.load())
        assertFalse(store.isLoggedIn.value)
        assertTrue(prefs.all.isEmpty())
    }
}
