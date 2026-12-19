package io.nekohasekai.sagernet

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Client for the isolated CloudNode Android API.
 *
 * Android API traffic uses the dedicated HTTPS listener on api.cloudnodes.ru:8443.
 * That listener is isolated from the public website, Marzban, Xray and port 443.
 * Device tokens are scoped to this installation and never embedded in the APK.
 */
class CloudNodeApi(context: Context) {

    companion object {
        private val BASE_URL = BuildConfig.CLOUDNODE_API_BASE_URL.trimEnd('/')
        private const val PREFS = "cloudnode_api_auth"
        private const val DEVICE_TOKEN = "device_token"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun hasDeviceToken(): Boolean = !preferences.getString(DEVICE_TOKEN, null).isNullOrBlank()

    /**
     * Registers this installation silently on first launch. This is device authentication,
     * not Telegram account linking.
     */
    fun ensureDeviceToken(deviceId: String) {
        if (hasDeviceToken()) return

        val payload = JSONObject().put("device_id", deviceId)
        val response = execute(
            path = "/api/v1/link/request",
            method = "POST",
            body = payload,
            authenticated = false
        )
        val token = response.optString("device_token")
        if (token.isBlank()) {
            throw IllegalStateException("API не вернул токен устройства")
        }
        preferences.edit().putString(DEVICE_TOKEN, token).apply()
    }

    fun get(path: String): JSONObject = execute(path, "GET", null, true)

    fun post(path: String, body: JSONObject = JSONObject()): JSONObject =
        execute(path, "POST", body, true)

    fun delete(path: String): JSONObject = execute(path, "DELETE", null, true)

    private fun execute(
        path: String,
        method: String,
        body: JSONObject?,
        authenticated: Boolean
    ): JSONObject {
        val builder = Request.Builder().url(BASE_URL + path)
        if (authenticated) {
            val token = preferences.getString(DEVICE_TOKEN, null)
                ?: throw IllegalStateException("Устройство ещё не зарегистрировано в CloudNode API")
            builder.header("Authorization", "Bearer $token")
        }

        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(
                (body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE)
            )
            "DELETE" -> builder.delete()
            else -> throw IllegalArgumentException("Unsupported HTTP method: $method")
        }

        client.newCall(builder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = responseBody.take(300)
                throw IllegalStateException("CloudNode API HTTP ${response.code}: ${detail.ifBlank { response.message }}")
            }
            return if (responseBody.isBlank()) JSONObject() else JSONObject(responseBody)
        }
    }
}
