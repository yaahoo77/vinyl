package pl.winyl.spotify

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pl.winyl.core.spotify.TokenStore
import pl.winyl.core.spotify.Tokens

/**
 * Tokeny zaszyfrowane AES/GCM. Gdy klucza nie da się użyć (np. po przeniesieniu danych na inny telefon),
 * magazyn zachowuje się jak pusty i trzeba się zalogować ponownie.
 */
class EncryptedTokenStore(
    private val prefs: SharedPreferences,
    private val key: () -> SecretKey = ::keystoreKey,
) : TokenStore {
    private val mutableIsLoggedIn = MutableStateFlow(prefs.contains(TOKENS))
    private var cached: Tokens? = null
    private var isRead = false

    val isLoggedIn: StateFlow<Boolean> = mutableIsLoggedIn.asStateFlow()

    override fun load(): Tokens? {
        if (!isRead) remember(prefs.getString(TOKENS, null)?.let(::decrypt))
        return cached
    }

    override fun save(tokens: Tokens) {
        val encrypted = encrypt(tokens)
        // Bez klucza sesja działa dalej z pamięci, a logowanie wróci po restarcie aplikacji.
        prefs.edit(commit = true) { if (encrypted != null) putString(TOKENS, encrypted) else remove(TOKENS) }
        remember(tokens)
    }

    override fun clear() {
        prefs.edit(commit = true) { remove(TOKENS) }
        remember(null)
    }

    private fun remember(tokens: Tokens?) {
        cached = tokens
        isRead = true
        mutableIsLoggedIn.value = tokens != null
    }

    private fun encrypt(tokens: Tokens): String? = withKey {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val plain = listOf(tokens.expiresAtMs, tokens.accessToken, tokens.refreshToken).joinToString("\n")
        val encrypted = cipher.doFinal(plain.toByteArray())
        listOf(cipher.iv, encrypted).joinToString(".") { Base64.encodeToString(it, Base64.NO_WRAP) }
    }

    private fun decrypt(text: String): Tokens? = withKey {
        val (iv, encrypted) = text.split('.').map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        }
        val (expiresAtMs, accessToken, refreshToken) = cipher.doFinal(encrypted).decodeToString().split('\n')
        Tokens(accessToken, refreshToken, expiresAtMs.toLong())
    }

    /** Keystore zgłasza awarie i jako GeneralSecurityException, i jako ProviderException. */
    private fun <T> withKey(block: () -> T): T? = try {
        block()
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }

    private companion object {
        const val TOKENS = "tokens"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "spotify_tokens"

private fun keystoreKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
}
