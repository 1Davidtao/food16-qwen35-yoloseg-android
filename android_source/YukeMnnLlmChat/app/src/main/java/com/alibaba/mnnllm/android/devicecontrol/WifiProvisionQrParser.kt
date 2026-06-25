package com.alibaba.mnnllm.android.devicecontrol

import org.json.JSONObject

data class AirFryerProvisionQr(
    val apSsid: String,
    val apPassword: String,
    val host: String,
    val port: Int
) {
    val hostPort: String
        get() = if (port == 80) host else "$host:$port"

    val baseUrl: String
        get() = AirFryerDeviceConfig.normalizeHost(hostPort)
}

data class HomeWifiQr(
    val ssid: String,
    val password: String
)

object WifiProvisionQrParser {
    fun parseDeviceQr(raw: String?): AirFryerProvisionQr? {
        val text = raw.orEmpty().trim()
        if (text.isBlank()) return null

        parseDeviceJson(text)?.let { return it }

        val prefix = "AFDEV:"
        if (!text.startsWith(prefix, ignoreCase = true)) return null
        val fields = parseKeyValuePayload(text.substring(prefix.length))
        val ssid = fields["S"].orEmpty().ifBlank { return null }
        val password = fields["P"].orEmpty()
        val host = fields["H"].orEmpty().ifBlank { "192.168.169.1" }
        val port = fields["O"]?.toIntOrNull() ?: 8080
        return AirFryerProvisionQr(ssid, password, host, port)
    }

    fun parseHomeWifiQr(raw: String?): HomeWifiQr? {
        val text = raw.orEmpty().trim()
        if (text.isBlank() || !text.startsWith("WIFI:", ignoreCase = true)) return null

        val fields = parseWifiPayload(text.substring("WIFI:".length).removeSuffix(";;"))
        val ssid = fields["S"].orEmpty().ifBlank { return null }
        val password = fields["P"].orEmpty()
        return HomeWifiQr(ssid, password)
    }

    private fun parseDeviceJson(text: String): AirFryerProvisionQr? {
        return runCatching {
            val json = JSONObject(text)
            val type = json.optString("type")
            if (!type.equals("air_fryer", ignoreCase = true)) return null
            val ssid = json.optString("ssid").ifBlank { return null }
            val password = json.optString("pwd", json.optString("password"))
            val host = json.optString("host", "192.168.169.1")
            val port = json.optInt("port", 8080)
            AirFryerProvisionQr(ssid, password, host, port)
        }.getOrNull()
    }

    private fun parseKeyValuePayload(payload: String): Map<String, String> {
        return payload.split(';')
            .mapNotNull { part ->
                val pair = part.split(':', limit = 2)
                if (pair.size != 2 || pair[0].isBlank()) null else pair[0] to unescapeWifiValue(pair[1])
            }
            .toMap()
    }

    private fun parseWifiPayload(payload: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val current = StringBuilder()
        val parts = mutableListOf<String>()
        var escaping = false

        payload.forEach { ch ->
            when {
                escaping -> {
                    current.append(ch)
                    escaping = false
                }
                ch == '\\' -> escaping = true
                ch == ';' -> {
                    parts.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) {
            parts.add(current.toString())
        }

        parts.forEach { part ->
            val keyEnd = part.indexOf(':')
            if (keyEnd > 0) {
                result[part.substring(0, keyEnd)] = unescapeWifiValue(part.substring(keyEnd + 1))
            }
        }
        return result
    }

    private fun unescapeWifiValue(value: String): String {
        val out = StringBuilder()
        var escaping = false
        value.forEach { ch ->
            if (escaping) {
                out.append(ch)
                escaping = false
            } else if (ch == '\\') {
                escaping = true
            } else {
                out.append(ch)
            }
        }
        return out.toString()
    }
}
