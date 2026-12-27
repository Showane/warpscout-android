package io.github.openwarpkit.warpscout.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * NexWay fork addition: connection to the owner's @NexWayBot worker.
 * The pairing token (generated in the bot's admin panel) is stored
 * AES-GCM-encrypted with an Android Keystore key — never in plain
 * preferences and never baked into the APK.
 */

const val NEXWAY_DEFAULT_SERVER = "https://masque-telegram-bot.johnsimondoe1998.workers.dev"

data class NexWayPendingScan(
    val kind: String, // "masque" | "amnezia"
    val protocol: String, // warpscout protocol id: awg31 | masque-h2 | masque
    val mode: String, // "replace" | "add"
    val topN: Int,
    val startedAt: Long
)

class NexWayStore(context: Context) {
    private val prefs = context.getSharedPreferences("nexway", Context.MODE_PRIVATE)

    var server: String
        get() = prefs.getString("server", NEXWAY_DEFAULT_SERVER)?.trim()?.trimEnd('/') ?: NEXWAY_DEFAULT_SERVER
        set(value) = prefs.edit().putString("server", value.trim().trimEnd('/')).apply()

    var lastResult: String
        get() = prefs.getString("last_result", "") ?: ""
        set(value) = prefs.edit().putString("last_result", value).apply()

    fun hasToken(): Boolean = !prefs.getString("token_enc", null).isNullOrBlank()

    fun saveToken(token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = cipher.doFinal(token.trim().encodeToByteArray())
        val packed = cipher.iv + ciphertext
        prefs.edit().putString("token_enc", Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    fun token(): String {
        val encoded = prefs.getString("token_enc", null) ?: return ""
        return runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            val iv = packed.copyOfRange(0, 12)
            val ciphertext = packed.copyOfRange(12, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(ciphertext).decodeToString()
        }.getOrDefault("")
    }

    fun savePending(pending: NexWayPendingScan) {
        prefs.edit()
            .putString("pending_kind", pending.kind)
            .putString("pending_protocol", pending.protocol)
            .putString("pending_mode", pending.mode)
            .putInt("pending_top_n", pending.topN)
            .putLong("pending_started_at", pending.startedAt)
            .apply()
    }

    fun pending(): NexWayPendingScan? {
        val kind = prefs.getString("pending_kind", null) ?: return null
        return NexWayPendingScan(
            kind = kind,
            protocol = prefs.getString("pending_protocol", "") ?: "",
            mode = prefs.getString("pending_mode", "replace") ?: "replace",
            topN = prefs.getInt("pending_top_n", 10),
            startedAt = prefs.getLong("pending_started_at", 0)
        )
    }

    fun clearPending() {
        prefs.edit()
            .remove("pending_kind").remove("pending_protocol").remove("pending_mode")
            .remove("pending_top_n").remove("pending_started_at")
            .apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "nexway-token-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

class NexWayException(message: String) : Exception(message)

object NexWayClient {
    private fun call(server: String, token: String, method: String, path: String, body: JSONObject? = null): JSONObject {
        val connection = URL(server.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            if (code == 401) throw NexWayException("توکن قبول نشد؛ از پنل ربات یک توکن تازه بساز و اینجا وارد کن.")
            if (code !in 200..299 || !json.optBoolean("ok")) {
                throw NexWayException("ربات جواب درستی نداد (HTTP $code)")
            }
            return json
        } catch (e: NexWayException) {
            throw e
        } catch (e: Exception) {
            throw NexWayException("اتصال به ربات نشد: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }

    /** Returns (masqueCount, amneziaCount). */
    fun status(server: String, token: String): Pair<Int, Int> {
        val counts = call(server, token, "GET", "/api/scanner/status").optJSONObject("counts") ?: JSONObject()
        return counts.optInt("masque") to counts.optInt("amnezia")
    }

    fun pushEndpoints(server: String, token: String, kind: String, mode: String, endpoints: List<String>): JSONObject =
        call(
            server, token, "POST", "/api/scanner/endpoints",
            JSONObject().put("kind", kind).put("mode", mode).put("endpoints", JSONArray(endpoints))
        )

    fun deleteAll(server: String, token: String, kind: String): Int =
        call(server, token, "DELETE", "/api/scanner/endpoints?kind=$kind").optInt("deleted")
}

/**
 * Picks the best endpoints from a finished scan report: only working
 * AND durable rows (a torn-down endpoint is exactly what dies in
 * Iran), sorted by in-tunnel ping, top [topN].
 */
fun nexWayBestEndpoints(resultJson: String?, topN: Int): List<String> {
    val results = runCatching { JSONObject(resultJson ?: "").optJSONArray("results") }.getOrNull()
        ?: return emptyList()
    data class Row(val endpoint: String, val ping: Double)
    val rows = mutableListOf<Row>()
    for (i in 0 until results.length()) {
        val row = results.optJSONObject(i) ?: continue
        if (!row.optBoolean("working") || !row.optBoolean("durable")) continue
        val endpoint = row.optString("endpoint").trim()
        if (endpoint.isBlank()) continue
        val ping = row.optDouble("tunnelPingMs").takeIf { it.isFinite() && it > 0 } ?: Double.MAX_VALUE
        rows.add(Row(endpoint, ping))
    }
    return rows.sortedBy { it.ping }.map { it.endpoint }.distinct().take(topN.coerceAtLeast(1))
}
