package xyz.mulegraph.shield.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import xyz.mulegraph.shield.BuildConfig
import xyz.mulegraph.shield.core.Indicator
import java.net.HttpURLConnection
import java.net.URL

/**
 * Client for the MuleHunter Shield Worker (Cloudflare). The Worker sends email from alerts@example.com only to an address
 * that was verified with a one-time code, and only from fixed templates. Raw SMS text and full account numbers are never sent.
 */
object ShieldApi {
    class ApiError(val code: Int, message: String) : Exception(message)

    val configured get() = BuildConfig.SHIELD_API_URL.isNotBlank()

    private suspend fun call(path: String, body: JSONObject, token: String? = null, readTimeoutMs: Int = 20_000): JSONObject = withContext(Dispatchers.IO) {
        if (!configured) throw ApiError(0, "No Shield API configured in this build (shield.properties)")
        val c = URL(BuildConfig.SHIELD_API_URL.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = readTimeoutMs
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-App-Key", BuildConfig.SHIELD_APP_KEY)
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            val j = runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", text.take(200)) }
            if (code !in 200..299) throw ApiError(code, j.optString("error", "HTTP $code"))
            j
        } finally {
            c.disconnect()
        }
    }

    /** Sends a 6-digit code to [email]; returns the signed challenge to send back with the code. */
    suspend fun register(email: String): String = call("/v1/register", JSONObject().put("email", email)).getString("challenge")

    /** Returns (device token, verified email). */
    suspend fun verify(challenge: String, code: String): Pair<String, String> =
        call("/v1/verify", JSONObject().put("challenge", challenge).put("code", code)).let { it.getString("token") to it.getString("email") }

    suspend fun alert(token: String, payload: JSONObject): String = call("/v1/alert", payload, token).optString("id")

    /** Plain-language explanation from the local Qwen model on the MuleHunter backend (names already replaced on the phone). */
    suspend fun explain(body: JSONObject): JSONObject = call("/v1/explain", body, readTimeoutMs = 130_000)

    suspend fun unregister(token: String) { runCatching { call("/v1/unregister", JSONObject(), token) } }

    /** The email shows the indicator's own text: title, summary, the evidence lines (already masked) and the steps. */
    fun alertPayload(ind: Indicator): JSONObject = JSONObject()
        .put("kind", ind.kind.name).put("severity", ind.severity.name).put("title", ind.title).put("summary", ind.summary)
        .put("facts", JSONArray(ind.evidence.take(6))).put("actions", JSONArray(ind.steps.take(5))).put("occurredAt", ind.t)

    fun testPayload(): JSONObject = JSONObject()
        .put("kind", "TEST").put("severity", "LOW").put("title", "Test alert from MuleHunter Shield")
        .put("summary", "Email alerts are working. You will get an email like this when the app sees a high-risk pattern on your account.")
        .put("facts", JSONArray()).put("actions", JSONArray()).put("occurredAt", System.currentTimeMillis())
}
