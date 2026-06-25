package com.alibaba.mnnllm.android.devicecontrol

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

object AirFryerDeviceDiscovery {
    private const val TAG = "AirFryerDiscovery"
    private const val PING_PATH = "/api/v1/ping"
    private const val SCAN_PARALLELISM = 32
    private val scanPorts = listOf(80, 8080)

    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(250, TimeUnit.MILLISECONDS)
        .readTimeout(250, TimeUnit.MILLISECONDS)
        .writeTimeout(250, TimeUnit.MILLISECONDS)
        .callTimeout(450, TimeUnit.MILLISECONDS)
        .build()

    suspend fun resolveAndSave(context: Context, preferredHost: String? = null): String? {
        return withContext(Dispatchers.IO) {
            findReachableHost(context, preferredHost)?.also {
                AirFryerDeviceConfig.setDeviceHost(context, it)
            }
        }
    }

    suspend fun findReachableHost(context: Context, preferredHost: String? = null): String? {
        return withContext(Dispatchers.IO) {
            validateHost(preferredHost)?.let { return@withContext it }

            val candidates = buildCandidates(context, preferredHost)
            for (chunk in candidates.chunked(SCAN_PARALLELISM)) {
                val found = chunk.map { candidate ->
                    async(Dispatchers.IO) { validateHost(candidate) }
                }.awaitAll().firstOrNull { it != null }

                if (!found.isNullOrBlank()) {
                    Log.i(TAG, "Found air fryer at $found")
                    return@withContext found
                }
            }
            null
        }
    }

    private fun validateHost(host: String?): String? {
        val trimmed = host.orEmpty().trim()
        if (trimmed.isBlank()) return null

        val baseUrl = AirFryerDeviceConfig.normalizeHost(trimmed)
        val url = "$baseUrl$PING_PATH"
        return try {
            val request = Request.Builder().url(url).get().build()
            fastClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string().orEmpty()
                if (!isAirFryerPing(body)) return null
                stripScheme(baseUrl)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isAirFryerPing(body: String): Boolean {
        return runCatching {
            val json = JSONObject(body)
            json.optInt("code", -1) == 0 &&
                json.optString("msg").contains("pong", ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun buildCandidates(context: Context, preferredHost: String?): List<String> {
        val prefixes = linkedSetOf<String>()
        hostPrefix(preferredHost)?.let(prefixes::add)
        wifiPrefix(context)?.let(prefixes::add)
        networkInterfacePrefixes().forEach(prefixes::add)

        val candidates = linkedSetOf<String>()
        prefixes.forEach { prefix ->
            for (host in 1..254) {
                scanPorts.forEach { port ->
                    candidates.add(formatHost("$prefix.$host", port))
                }
            }
        }
        return candidates.toList()
    }

    private fun wifiPrefix(context: Context): String? {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        val ip = wifiManager.dhcpInfo?.ipAddress ?: return null
        if (ip == 0) return null
        val text = littleEndianIpToString(ip)
        return text.substringBeforeLast('.', missingDelimiterValue = "")
            .ifBlank { null }
    }

    private fun networkInterfacePrefixes(): List<String> {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress.orEmpty() }
                .filter { it.startsWith("192.168.") || it.startsWith("10.") || is172PrivateIp(it) }
                .mapNotNull { ip ->
                    ip.substringBeforeLast('.', missingDelimiterValue = "").ifBlank { null }
                }
                .toList()
        }.getOrDefault(emptyList())
    }

    private fun is172PrivateIp(ip: String): Boolean {
        val second = ip.split('.').getOrNull(1)?.toIntOrNull() ?: return false
        return ip.startsWith("172.") && second in 16..31
    }

    private fun hostPrefix(host: String?): String? {
        val ip = stripScheme(host.orEmpty())
            .substringBefore('/')
            .substringBefore(':')
        val parts = ip.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 }) {
            return null
        }
        return parts.take(3).joinToString(".")
    }

    private fun formatHost(ip: String, port: Int): String {
        return if (port == 80) ip else "$ip:$port"
    }

    private fun stripScheme(host: String): String {
        return host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
    }

    private fun littleEndianIpToString(value: Int): String {
        return listOf(
            value and 0xff,
            (value shr 8) and 0xff,
            (value shr 16) and 0xff,
            (value shr 24) and 0xff
        ).joinToString(".")
    }
}
