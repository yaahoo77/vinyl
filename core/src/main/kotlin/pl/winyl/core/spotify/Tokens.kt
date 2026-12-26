package pl.winyl.core.spotify

data class Tokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
) {
    override fun toString() = "Tokens(expiresAtMs=$expiresAtMs)"
}

/**
 * Trwały magazyn tokenów. Metody są wołane na Dispatchers.IO i nigdy równolegle,
 * a [load] przed każdym zapytaniem do API.
 */
interface TokenStore {
    fun load(): Tokens?
    fun save(tokens: Tokens)
    fun clear()
}
