package app.rutea.android.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Public settings of the Rutea backend (no secrets: the publishable key is meant to ship in apps). */
object AppConfig {
    const val SUPABASE_URL = "https://xpdqvvinserdxgbmvjmv.supabase.co"
    const val SUPABASE_KEY = "sb_publishable_-qV3gfKqOoSxlWZd5xJ1sg_NkZ8S0uu"
}

/**
 * Accounts live in Supabase Auth (same as the web and iOS apps). Sign-up and password reset use
 * the code from the e-mail, so everything happens inside the app. Tokens are stored encrypted
 * with a Keystore key; the API verifies the access token on every request.
 */
class SupabaseAuth internal constructor(private val store: TokenStore) {
    @Serializable
    data class Session(val accessToken: String, val refreshToken: String, val expiresAt: Long)

    enum class OtpType(val wire: String) { SIGNUP("signup"), RECOVERY("recovery") }

    @Serializable
    private class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String,
        @SerialName("expires_in") val expiresIn: Long,
    )

    @Serializable
    private class AuthErrorBody(
        @SerialName("error_code") val errorCode: String? = null,
        val error: String? = null,
    )

    private val mutex = Mutex()

    private var stored: Session?
        get() = store.read()?.let { runCatching { json.decodeFromString<Session>(it) }.getOrNull() }
        set(value) = if (value == null) store.clear() else store.save(json.encodeToString(value))

    val isSignedIn: Boolean get() = stored != null

    suspend fun signIn(email: String, password: String) {
        keep(call("POST", "token?grant_type=password", buildJsonObject { put("email", email); put("password", password) }))
    }

    /** True when the account is ready (e-mail confirmation off); false when a code was sent. */
    suspend fun signUp(name: String, email: String, password: String): Boolean {
        val text = call("POST", "signup", buildJsonObject {
            put("email", email); put("password", password)
            putJsonObject("data") { put("name", name) }
        })
        val session = runCatching { parse(text) }.getOrNull() ?: return false
        stored = session
        return true
    }

    suspend fun verify(email: String, code: String, type: OtpType) {
        keep(call("POST", "verify", buildJsonObject { put("email", email); put("token", code); put("type", type.wire) }))
    }

    suspend fun resendSignupCode(email: String) {
        call("POST", "resend", buildJsonObject { put("email", email); put("type", "signup") })
    }

    suspend fun sendRecoveryCode(email: String) {
        call("POST", "recover", buildJsonObject { put("email", email) })
    }

    /** After `verify(RECOVERY)` the user is signed in and can choose a new password. */
    suspend fun updatePassword(password: String) {
        call("PUT", "user", buildJsonObject { put("password", password) }, bearer = accessToken())
    }

    suspend fun signOut() {
        stored?.let { s -> runCatching { call("POST", "logout", buildJsonObject {}, bearer = s.accessToken) } }
        stored = null
    }

    fun clear() { stored = null }

    /** Debug builds only: signs in to a local API that keeps its own accounts (intent extra `apiToken`). */
    fun useTestToken(token: String) { stored = Session(token, "", System.currentTimeMillis() + 86_400_000) }

    /** A valid access token, refreshed shortly before it expires. */
    suspend fun accessToken(): String {
        val s = stored ?: throw ApiError("UNAUTHENTICATED")
        if (s.expiresAt - System.currentTimeMillis() > 60_000) return s.accessToken
        return refresh(s.accessToken).accessToken
    }

    /** Refreshes the session; concurrent callers share one request. */
    suspend fun refresh(staleToken: String? = null): Session = mutex.withLock {
        val s = stored ?: throw ApiError("UNAUTHENTICATED")
        // Another caller refreshed while we waited.
        if (staleToken != null && s.accessToken != staleToken && s.expiresAt - System.currentTimeMillis() > 60_000) return s
        try {
            parse(call("POST", "token?grant_type=refresh_token", buildJsonObject { put("refresh_token", s.refreshToken) })).also { stored = it }
        } catch (e: ApiError) {
            if (e.code == ApiError.OFFLINE.code) throw e
            stored = null
            throw ApiError("UNAUTHENTICATED")
        }
    }

    private fun keep(text: String) { stored = parse(text) }

    private fun parse(text: String): Session {
        val r = json.decodeFromString<TokenResponse>(text)
        return Session(r.accessToken, r.refreshToken, System.currentTimeMillis() + r.expiresIn * 1000)
    }

    private suspend fun call(method: String, path: String, body: JsonObject, bearer: String? = null): String = withContext(Dispatchers.IO) {
        val conn = URL("${AppConfig.SUPABASE_URL}/auth/v1/$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("apikey", AppConfig.SUPABASE_KEY)
            conn.setRequestProperty("Content-Type", "application/json")
            bearer?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) throw error(text, status)
            text
        } catch (e: ApiError) {
            throw e
        } catch (e: IOException) {
            throw ApiError.OFFLINE
        } finally {
            conn.disconnect()
        }
    }

    /** Supabase Auth error codes → Spanish messages (same as iOS). */
    private fun error(text: String, status: Int): ApiError {
        val b = runCatching { json.decodeFromString<AuthErrorBody>(text) }.getOrNull()
        val code = b?.errorCode ?: b?.error ?: if (status == 429) "over_request_rate_limit" else "unknown"
        val msg = when (code) {
            "invalid_credentials", "invalid_grant" -> "Correo o contraseña incorrectos."
            "email_not_confirmed" -> return ApiError("EMAIL_NOT_CONFIRMED", "Confirma tu correo con el código que te hemos enviado.")
            "user_already_exists", "email_exists" -> "Ya hay una cuenta con ese correo. Entra o recupera la contraseña."
            "weak_password" -> "La contraseña es demasiado débil. Usa al menos 8 caracteres."
            "otp_expired" -> "El código no es correcto o ha caducado. Pide uno nuevo."
            "validation_failed", "email_address_invalid" -> "Revisa el correo electrónico."
            "over_email_send_rate_limit", "over_request_rate_limit" -> "Demasiados intentos. Espera un momento."
            "same_password" -> "La nueva contraseña debe ser distinta de la anterior."
            "signup_disabled" -> "Ahora mismo no se pueden crear cuentas."
            else -> "Algo ha fallado. Inténtalo de nuevo."
        }
        return ApiError(code.uppercase(), msg)
    }
}
