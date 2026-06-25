package com.alibaba.mnnllm.android.devicecontrol

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

data class WifiProvisionHotspotResult(
    val success: Boolean,
    val message: String,
    val session: WifiProvisionHotspotSession? = null
)

class WifiProvisionHotspotSession internal constructor(
    private val connectivityManager: ConnectivityManager,
    internal val network: Network,
    internal val callback: ConnectivityManager.NetworkCallback,
    private val previousNetwork: Network?
) {
    suspend fun configureWifi(deviceQr: AirFryerProvisionQr, ssid: String, password: String): WifiProvisionResult {
        return withContext(Dispatchers.IO) {
            connectivityManager.bindProcessToNetwork(network)
            WifiProvisionClient(deviceQr.baseUrl).configureWifi(ssid, password)
        }
    }

    fun close() {
        connectivityManager.bindProcessToNetwork(previousNetwork)
        runCatching { connectivityManager.unregisterNetworkCallback(callback) }
    }
}

object AirFryerProvisionNetwork {
    suspend fun connectToDeviceHotspot(
        context: Context,
        deviceQr: AirFryerProvisionQr
    ): WifiProvisionHotspotResult {
        val directResult = WifiProvisionClient(deviceQr.baseUrl).getProvisionInfo()
        if (directResult.success) {
            return WifiProvisionHotspotResult(true, "device_hotspot_connected")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return WifiProvisionHotspotResult(false, "device_hotspot_manual_connect_required")
        }

        return withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val connectivityManager = appContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val session = awaitProvisionNetwork(connectivityManager, appContext, deviceQr)
                ?: return@withContext WifiProvisionHotspotResult(false, "device_hotspot_unavailable")
            val previousNetwork = connectivityManager.boundNetworkForProcess
            val hotspotSession = WifiProvisionHotspotSession(
                connectivityManager,
                session.network,
                session.callback,
                previousNetwork
            )
            connectivityManager.bindProcessToNetwork(session.network)
            val probeResult = WifiProvisionClient(deviceQr.baseUrl).getProvisionInfo()
            if (probeResult.success) {
                WifiProvisionHotspotResult(true, "device_hotspot_connected", hotspotSession)
            } else {
                hotspotSession.close()
                WifiProvisionHotspotResult(false, "device_hotspot_http_unreachable:${probeResult.message}")
            }
        }
    }

    suspend fun configureWifi(
        context: Context,
        deviceQr: AirFryerProvisionQr?,
        hotspotSession: WifiProvisionHotspotSession?,
        ssid: String,
        password: String
    ): WifiProvisionResult {
        if (deviceQr != null && hotspotSession != null) {
            return hotspotSession.configureWifi(deviceQr, ssid, password)
        }
        val directClient = WifiProvisionClient(deviceQr?.baseUrl ?: AirFryerDeviceConfig.normalizeHost(AirFryerDeviceConfig.DEFAULT_PROVISION_HOST))
        val directResult = directClient.configureWifi(ssid, password)
        if (directResult.success || deviceQr == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return directResult
        }

        return runCatching {
            withProvisionNetwork(context, deviceQr) {
                WifiProvisionClient(deviceQr.baseUrl).configureWifi(ssid, password)
            }
        }.getOrElse { error ->
            directResult.copy(message = error.message ?: directResult.message)
        }
    }

    private suspend fun withProvisionNetwork(
        context: Context,
        deviceQr: AirFryerProvisionQr,
        block: suspend () -> WifiProvisionResult
    ): WifiProvisionResult {
        return withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val connectivityManager = appContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val session = awaitProvisionNetwork(connectivityManager, appContext, deviceQr)
                ?: return@withContext WifiProvisionResult(false, "device_hotspot_unavailable")
            val previousNetwork = connectivityManager.boundNetworkForProcess
            try {
                connectivityManager.bindProcessToNetwork(session.network)
                block()
            } finally {
                connectivityManager.bindProcessToNetwork(previousNetwork)
                runCatching { connectivityManager.unregisterNetworkCallback(session.callback) }
            }
        }
    }

    private suspend fun awaitProvisionNetwork(
        connectivityManager: ConnectivityManager,
        context: Context,
        deviceQr: AirFryerProvisionQr
    ): ProvisionNetworkSession? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val specifierBuilder = WifiNetworkSpecifier.Builder()
            .setSsid(deviceQr.apSsid)
        if (deviceQr.apPassword.length >= 8) {
            specifierBuilder.setWpa2Passphrase(deviceQr.apPassword)
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        return suspendCancellableCoroutine { continuation ->
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (continuation.isActive) {
                        continuation.resume(ProvisionNetworkSession(network, this))
                    }
                }

                override fun onUnavailable() {
                    runCatching { connectivityManager.unregisterNetworkCallback(this) }
                    if (continuation.isActive) {
                        continuation.resume(null)
                    }
                }
            }

            continuation.invokeOnCancellation {
                runCatching { connectivityManager.unregisterNetworkCallback(callback) }
            }

            runCatching {
                connectivityManager.requestNetwork(request, callback, 60_000)
            }.onFailure { error ->
                runCatching { connectivityManager.unregisterNetworkCallback(callback) }
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
        }
    }

    private data class ProvisionNetworkSession(
        val network: Network,
        val callback: ConnectivityManager.NetworkCallback
    )
}
