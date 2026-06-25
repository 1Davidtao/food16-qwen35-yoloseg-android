package com.alibaba.mnnllm.android.devicecontrol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WifiProvisionResult(
    val success: Boolean,
    val message: String,
    val body: String = ""
)

class WifiProvisionClient(
    private val baseUrl: String = AirFryerDeviceConfig.normalizeHost(AirFryerDeviceConfig.DEFAULT_PROVISION_HOST)
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    suspend fun getProvisionInfo(): WifiProvisionResult {
        return request("/api/v1/wifi/provision/info")
    }

    suspend fun configureWifi(ssid: String, password: String): WifiProvisionResult {
        val encodedSsid = URLEncoder.encode(ssid, "UTF-8")
        val encodedPassword = URLEncoder.encode(password, "UTF-8")
        return request("/api/v1/wifi/config?ssid=$encodedSsid&pwd=$encodedPassword")
    }

    private suspend fun request(path: String): WifiProvisionResult {
        return withContext(Dispatchers.IO) {
            try {
                val url = if (path.startsWith("/")) "$baseUrl$path" else "$baseUrl/$path"
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    val jsonMessage = runCatching {
                        val json = JSONObject(body)
                        val code = json.optInt("code", if (response.isSuccessful) 0 else -1)
                        val msg = json.optString("msg", body)
                        code to msg
                    }.getOrDefault((if (response.isSuccessful) 0 else -1) to body)

                    val success = response.isSuccessful && jsonMessage.first == 0
                    WifiProvisionResult(
                        success = success,
                        message = jsonMessage.second.ifBlank { if (success) "ok" else "failed" },
                        body = body
                    )
                }
            } catch (e: Exception) {
                WifiProvisionResult(false, e.message ?: "network error")
            }
        }
    }
}
