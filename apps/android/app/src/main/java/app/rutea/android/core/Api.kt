package app.rutea.android.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.rutea.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ApiError(val code: String, private val serverMessage: String? = null) : Exception(code) {
    override val message: String get() = MESSAGES[code] ?: serverMessage ?: "Algo ha fallado. Inténtalo de nuevo."

    companion object {
        val OFFLINE get() = ApiError("OFFLINE")
        val MESSAGES = mapOf(
            "VALIDATION" to "Hay campos que no son correctos. Revísalos e inténtalo de nuevo.",
            "UNAUTHENTICATED" to "Tu sesión ha caducado. Vuelve a entrar.",
            "INVALID_CREDENTIALS" to "Correo o contraseña incorrectos.",
            "EMAIL_TAKEN" to "No se ha podido crear la cuenta con ese correo.",
            "RATE_LIMITED" to "Demasiados intentos. Espera un momento.",
            "ADDRESS_NOT_FOUND" to "No hemos encontrado esa dirección. Revisa la calle, el número y el código postal.",
            "ADDRESS_AMBIGUOUS" to "Hay varias direcciones posibles. Elige la correcta.",
            "PROVIDER_UNAVAILABLE" to "El servicio de mapas no responde. Inténtalo en unos minutos.",
            "ROUTE_TOO_LARGE" to "La ruta tiene demasiadas paradas.",
            "NO_DELIVERIES" to "Añade al menos una entrega.",
            "ROUTE_NOT_EDITABLE" to "Esta ruta ya no se puede editar.",
            "OCR_FAILED" to "No hemos podido leer la etiqueta. Prueba con más luz o escribe la dirección.",
            "OFFLINE" to "Sin conexión. Lo guardamos y lo enviamos cuando vuelva la red.",
            // The server's own texts for these are in Portuguese, for the web app.
            "CONFLICT" to "Esto ha cambiado mientras tanto. Vuelve a abrirlo e inténtalo de nuevo.",
            "FORBIDDEN" to "No tienes permiso para hacer esto.",
            "NOT_FOUND" to "Ya no existe o ya no tienes acceso.",
            "INVITE_NOT_FOUND" to "Este código no existe, ya se ha usado o ha caducado.",
            "COMPANY_PLAN_REQUIRED" to "La empresa no tiene un plan activo. El dueño puede elegirlo en Ajustes > Empresa.",
            "COMPANY_PLAN_FULL" to "La empresa ya tiene todos los repartidores de su plan.",
            "COMPANY_NO_PLACE" to "Ahora mismo no hay sitio en esta empresa. Avisa a quien te dio el código: puedes volver a usarlo.",
            "ALREADY_MEMBER" to "Ya formas parte de esta empresa.",
            "IMPORT_UNREADABLE" to "No hemos podido leer este archivo. Guarda la hoja como .xlsx o .csv.",
            "IMPORT_NO_ADDRESS" to "No encontramos direcciones. La hoja necesita una fila con los títulos de las columnas, y una llamada «Dirección».",
            "IMPORT_TOO_LONG" to "La hoja tiene más de 150 entregas. Divídela en dos.",
            "PLAN_LIMIT" to "Has llegado al límite del plan gratuito.",
        )
    }
}

// coerceInputValues: a value added by the server later on becomes the default instead of breaking the route.
val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; coerceInputValues = true }

/**
 * Talks to the Derepart API (apps/api). Native clients send `X-Derepart-Client: native` and a
 * Bearer token, so no cookies are involved (same contract as the iOS APIClient).
 */
class ApiClient(context: Context) {
    private val prefs = context.getSharedPreferences("rutea", Context.MODE_PRIVATE)
    val auth = SupabaseAuth(TokenStore(context))

    /** Fixed in release builds; debug builds accept an override (intent extra `apiBaseURL`, for QA). */
    var baseUrl: String
        get() = (if (BuildConfig.DEBUG) prefs.getString("apiBaseURL", null)?.takeIf { it.isNotBlank() } else null)
            ?: BuildConfig.API_BASE_URL.ifBlank { "https://rutea-api.noobperdido.com" }
        set(value) = prefs.edit().putString("apiBaseURL", value.trim().trimEnd('/')).apply()

    suspend inline fun <reified T> get(path: String): T = decode(send("GET", path, null))
    suspend inline fun <reified T, reified B> post(path: String, body: B): T = decode(send("POST", path, json.encodeToString(body)))
    suspend inline fun <reified T, reified B> put(path: String, body: B): T = decode(send("PUT", path, json.encodeToString(body)))
    /** `body` is JSON already: some changes have to send a null. */
    suspend inline fun <reified T> patch(path: String, body: String): T = decode(send("PATCH", path, body))
    suspend inline fun <reified T> deleteReturning(path: String): T = decode(send("DELETE", path, null))
    suspend fun delete(path: String) { send("DELETE", path, null) }

    inline fun <reified T> decode(text: String): T = json.decodeFromString(text.ifBlank { "{}" })

    @Serializable private class ErrorWrapper(val error: E) { @Serializable class E(val code: String, val message: String? = null) }

    suspend fun send(method: String, path: String, body: String?): String = raw(method, path, body).decodeToString()
    /** The body as it comes, for images. */
    suspend fun bytes(path: String): ByteArray = raw("GET", path, null)

    private suspend fun raw(method: String, path: String, body: String?, retried: Boolean = false): ByteArray {
        val token = if (auth.isSignedIn) auth.accessToken() else null
        return try {
            rawSend(method, path, body, token)
        } catch (e: ApiError) {
            // The token may have been revoked or expired early: refresh once and retry.
            if (e.code != "UNAUTHENTICATED" || token == null || retried) throw e
            auth.refresh(token)
            raw(method, path, body, retried = true)
        }
    }

    private suspend fun rawSend(method: String, path: String, body: String?, token: String?): ByteArray = withContext(Dispatchers.IO) {
        val conn = (URL(baseUrl + path).openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("X-Derepart-Client", "native")
            conn.setRequestProperty("Accept", "application/json")
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = conn.responseCode
            val answer = (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            if (status !in 200..299) {
                val w = runCatching { json.decodeFromString<ErrorWrapper>(answer.decodeToString()) }.getOrNull()
                throw w?.let { ApiError(it.error.code, it.error.message) } ?: ApiError(if (status == 401) "UNAUTHENTICATED" else "INTERNAL")
            }
            answer
        } catch (e: ApiError) {
            throw e
        } catch (e: UnknownHostException) {
            throw ApiError.OFFLINE
        } catch (e: SocketTimeoutException) {
            throw ApiError.OFFLINE
        } catch (e: IOException) {
            throw ApiError.OFFLINE
        } finally {
            conn.disconnect()
        }
    }
}

/** Session token encrypted with a key that lives in the Android Keystore and never leaves this device. */
internal class TokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("rutea_secure", Context.MODE_PRIVATE)
    private val alias = "rutea_session"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    fun save(value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = c.doFinal(value.toByteArray())
        prefs.edit()
            .putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(data, Base64.NO_WRAP))
            .apply()
    }

    fun read(): String? = runCatching {
        val iv = Base64.decode(prefs.getString("iv", null) ?: return null, Base64.NO_WRAP)
        val data = Base64.decode(prefs.getString("data", null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        String(c.doFinal(data))
    }.getOrNull()

    fun clear() = prefs.edit().clear().apply()
}
