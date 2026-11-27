package com.questtune.quest3s.apply

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RemoteCapabilitiesPayload(
    val deviceConnected: Boolean,
    val adbServerReused: Boolean,
    val deviceSerial: String?,
    val deviceModel: String?,
    val androidRelease: String?,
    val sdkInt: Int?,
    val controlConfirmedOnFirmware: Map<String, Boolean>,
    val controlNotes: Map<String, String>
)

open class AdbBridgeException(message: String, cause: Throwable? = null) : Exception(message, cause)

class AdbBridgeDisconnectedException(
    message: String,
    cause: Throwable? = null
) : AdbBridgeException(message, cause)

class AdbBridgeCommandException(
    message: String,
    cause: Throwable? = null
) : AdbBridgeException(message, cause)

interface AdbBridgeClient {
    suspend fun fetchCapabilities(baseUrl: String): RemoteCapabilitiesPayload
    suspend fun getProperty(baseUrl: String, propertyName: String): String?
    suspend fun setProperty(baseUrl: String, propertyName: String, value: String)
}

/**
 * Cliente HTTP sem dependências externas para comunicação com o auxiliar local ADB no Mac Intel.
 * O auxiliar no Mac executa `adb shell getprop/setprop` reutilizando o servidor ADB oficial.
 */
class HttpAdbBridgeClient(
    private val connectTimeoutMs: Int = 2500,
    private val readTimeoutMs: Int = 4000
) : AdbBridgeClient {

    override suspend fun fetchCapabilities(baseUrl: String): RemoteCapabilitiesPayload =
        withContext(Dispatchers.IO) {
            val response = executeRequest(
                method = "GET",
                urlString = "${baseUrl.trimEnd('/')}/api/v1/capabilities",
                jsonBody = null
            )
            val confirmedMap = linkedMapOf<String, Boolean>()
            val notesMap = linkedMapOf<String, String>()
            val controlsObj = response.optJSONObject("controls")
            if (controlsObj != null) {
                val keys = controlsObj.keys()
                while (keys.hasNext()) {
                    val prop = keys.next()
                    val item = controlsObj.optJSONObject(prop) ?: continue
                    confirmedMap[prop] = item.optBoolean("confirmed_on_firmware", false)
                    val note = item.optString("note", "")
                    if (note.isNotBlank()) {
                        notesMap[prop] = note
                    }
                }
            }
            RemoteCapabilitiesPayload(
                deviceConnected = response.optBoolean("device_connected", false),
                adbServerReused = response.optBoolean("adb_server_reused", true),
                deviceSerial = response.optNullableString("device_serial"),
                deviceModel = response.optNullableString("device_model"),
                androidRelease = response.optNullableString("android_release"),
                sdkInt = if (response.isNull("sdk_int")) null else response.optInt("sdk_int"),
                controlConfirmedOnFirmware = confirmedMap,
                controlNotes = notesMap
            )
        }

    override suspend fun getProperty(baseUrl: String, propertyName: String): String? =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(propertyName, "UTF-8")
            val response = executeRequest(
                method = "GET",
                urlString = "${baseUrl.trimEnd('/')}/api/v1/prop?name=$encoded",
                jsonBody = null
            )
            if (response.isNull("value")) null else response.optString("value").ifEmpty { null }
        }

    override suspend fun setProperty(baseUrl: String, propertyName: String, value: String): Unit =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("name", propertyName)
                .put("value", value)
                .toString()
            executeRequest(
                method = "POST",
                urlString = "${baseUrl.trimEnd('/')}/api/v1/prop",
                jsonBody = payload
            )
        }

    private fun executeRequest(
        method: String,
        urlString: String,
        jsonBody: String?
    ): JSONObject {
        val connection = try {
            (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Accept", "application/json")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
        } catch (ex: Exception) {
            throw AdbBridgeDisconnectedException("URL do auxiliar inválida ou inacessível: $urlString", ex)
        }

        return try {
            if (jsonBody != null) {
                connection.outputStream.use { out ->
                    out.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (code !in 200..299) {
                val errorType = json?.optString("error_code", "") ?: ""
                val errorMessage = json?.optString("error", "HTTP $code") ?: "HTTP $code"
                if (code == 503 || errorType == "DEVICE_DISCONNECTED") {
                    throw AdbBridgeDisconnectedException(errorMessage)
                }
                throw AdbBridgeCommandException(errorMessage)
            }
            json ?: JSONObject()
        } catch (ex: AdbBridgeException) {
            throw ex
        } catch (ex: Exception) {
            throw AdbBridgeDisconnectedException(
                "Falha de conexão com o auxiliar ADB no Mac ($urlString): ${ex.message}",
                ex
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}
