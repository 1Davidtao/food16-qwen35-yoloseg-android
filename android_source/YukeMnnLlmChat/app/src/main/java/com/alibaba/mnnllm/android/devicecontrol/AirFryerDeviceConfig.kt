package com.alibaba.mnnllm.android.devicecontrol

import android.content.Context

object AirFryerDeviceConfig {
    private const val PREF_NAME = "air_fryer_device_config"
    private const val KEY_DEVICE_HOST = "device_host"
    private const val LEGACY_DEFAULT_DEVICE_HOST = "192.168.20.87:8080"
    private const val DEFAULT_DEVICE_HOST = "192.168.20.116"
    const val DEFAULT_PROVISION_HOST = "192.168.169.1:8080"

    fun getDeviceHost(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_DEVICE_HOST, null).orEmpty().trim()
        return if (stored.isBlank() || stored == LEGACY_DEFAULT_DEVICE_HOST) {
            DEFAULT_DEVICE_HOST
        } else {
            stored
        }
    }

    fun setDeviceHost(context: Context, host: String) {
        val normalized = normalizeHost(host).removePrefix("http://").removePrefix("https://")
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEVICE_HOST, normalized)
            .apply()
    }

    fun getDeviceBaseUrl(context: Context): String {
        return normalizeHost(getDeviceHost(context))
    }

    fun normalizeHost(host: String): String {
        val trimmed = host.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return "http://$DEFAULT_DEVICE_HOST"
        }
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }
}
