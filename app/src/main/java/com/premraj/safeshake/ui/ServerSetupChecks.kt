package com.premraj.safeshake.ui

import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.tracking.TrackingPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream

internal data class ServerCheck(val origin: String = "", val tracking: Boolean = false, val audio: Boolean = false,
    val message: String = "Server compatibility has not been checked in this app session.", val photo: Boolean = false, val whatsapp: Boolean = false, val direct: Boolean = false,
    val whatsappTransport: String = "cloud_api")
internal object ServerSetupChecks {
    val status = MutableStateFlow(ServerCheck())
    suspend fun check(endpoint: String): ServerCheck = withContext(Dispatchers.IO) {
        val origin = TrackingPolicy.endpoint(endpoint, BuildConfig.DEBUG)
            ?: return@withContext ServerCheck(message = "Save a valid server address first.")
        val connection = URL("$origin/v1/capabilities").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000; connection.readTimeout = 8000
            val code = connection.responseCode
            require(code == 200 || code == 503)
            val bytes = (if (code == 200) connection.inputStream else connection.errorStream ?: error("No capability response")).use { input ->
                val output = ByteArrayOutputStream(); val buffer = ByteArray(1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; require(output.size() + n <= 8192); output.write(buffer, 0, n) }
                output.toByteArray()
            }
            val data = JSONObject(String(bytes, Charsets.UTF_8)); val capabilities = data.getJSONObject("capabilities")
            require(data.optInt("apiVersion") == 1 && data.getJSONObject("session").getLong("maxDurationMs") == TrackingPolicy.SESSION_MS)
            ServerCheck(origin, capabilities.optBoolean("tracking"), capabilities.optBoolean("audioBackup"), "Server connected. Tracking ${if (capabilities.optBoolean("tracking")) "available" else "unavailable"}; audio ${if (capabilities.optBoolean("audioBackup")) "available" else "unavailable"}; photo ${if (capabilities.optBoolean("photoBackup")) "available" else "unavailable"}; Direct alerts ${if (capabilities.optBoolean("directAlerts")) "available" else "not configured"}; WhatsApp ${if (capabilities.optBoolean("whatsapp")) "configured (check sender connection)" else "not configured"}.", capabilities.optBoolean("photoBackup"), capabilities.optBoolean("whatsapp"), capabilities.optBoolean("directAlerts"), data.optJSONObject("whatsapp")?.optString("transport", "cloud_api") ?: "cloud_api")
        } catch (_: Exception) { ServerCheck(origin, message = "Server unavailable or incompatible. Check HTTPS, database and audio storage before enabling sharing.") }
        finally { connection.disconnect() }
    }
}
