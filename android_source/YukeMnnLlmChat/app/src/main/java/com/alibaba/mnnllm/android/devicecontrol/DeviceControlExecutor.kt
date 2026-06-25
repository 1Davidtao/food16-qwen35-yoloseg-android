package com.alibaba.mnnllm.android.devicecontrol

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

data class DeviceControlExecutionResult(
    val successCount: Int,
    val failureCount: Int,
    val totalCount: Int,
    val failedActions: List<String> = emptyList()
) {
    val isSuccess: Boolean
        get() = failureCount == 0 && successCount == totalCount

    fun toChatMessage(summary: String): String {
        return if (isSuccess) {
            "已下发：$summary"
        } else {
            val failedPreview = failedActions.take(3).joinToString("、")
            "设备控制未完成：成功 $successCount/$totalCount。请确认手机和空气炸锅在同一 WiFi。$failedPreview"
        }
    }

    fun toToastMessage(successMessage: String): String {
        return if (isSuccess) {
            successMessage
        } else {
            "下发失败：成功 $successCount/$totalCount，请检查设备连接"
        }
    }
}

class DeviceControlExecutor(
    private val context: Context,
    private var baseUrl: String = AirFryerDeviceConfig.getDeviceBaseUrl(context)
) {
    private enum class TempUnit { C, F }

    private val requestGapMs = 250L
    private val modeSwitchGapMs = 650L
    private val maxBusyRetry = 2
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    suspend fun execute(actions: List<String>): DeviceControlExecutionResult {
        if (actions.isEmpty()) {
            return DeviceControlExecutionResult(0, 0, 0)
        }
        val executableActions = sanitizeActions(actions)
        if (executableActions.isEmpty()) {
            return DeviceControlExecutionResult(
                successCount = 0,
                failureCount = actions.size,
                totalCount = actions.size,
                failedActions = actions.map { "${it.trim()} invalid" }
            )
        }
        return withContext(Dispatchers.IO) {
            executeWithDiscoveryRetry(executableActions)
        }
    }

    suspend fun ping(): DeviceControlExecutionResult {
        return withContext(Dispatchers.IO) {
            executeWithDiscoveryRetry(listOf("/api/v1/ping"))
        }
    }

    private suspend fun executeWithDiscoveryRetry(actions: List<String>): DeviceControlExecutionResult {
        refreshBaseUrlFromDiscovery()
        val firstResult = executeInternal(actions, fetchCurrentTempUnit())
        if (firstResult.isSuccess || !shouldTryDiscovery(firstResult)) {
            return firstResult
        }

        val previousBaseUrl = baseUrl
        val discoveredHost = refreshBaseUrlFromDiscovery() ?: return firstResult
        if (AirFryerDeviceConfig.normalizeHost(discoveredHost) == previousBaseUrl) {
            return firstResult
        }
        return executeInternal(actions, fetchCurrentTempUnit())
    }

    private suspend fun refreshBaseUrlFromDiscovery(): String? {
        val discoveredHost = AirFryerDeviceDiscovery.resolveAndSave(
            context,
            AirFryerDeviceConfig.getDeviceHost(context)
        ) ?: return null

        baseUrl = AirFryerDeviceConfig.normalizeHost(discoveredHost)
        Log.i(TAG, "Using discovered air fryer host: $discoveredHost")
        return discoveredHost
    }

    private suspend fun executeInternal(
        actions: List<String>,
        currentTempUnit: TempUnit
    ): DeviceControlExecutionResult {
        var successCount = 0
        var failureCount = 0
        val failedActions = mutableListOf<String>()

        for ((index, action) in actions.withIndex()) {
            val normalizedAction = normalizeActionForExecution(action, currentTempUnit)
            val url = resolveUrl(normalizedAction)
            val request = Request.Builder().url(url).get().build()
            var done = false
            var attempt = 0

            while (!done) {
                try {
                    client.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (response.isSuccessful) {
                            val busy = isBusyResponse(body)
                            if (busy && attempt < maxBusyRetry) {
                                attempt += 1
                                delay(actionGapMs(normalizedAction))
                            } else if (busy) {
                                failureCount += 1
                                failedActions.add("$normalizedAction busy")
                                done = true
                            } else {
                                successCount += 1
                                done = true
                            }
                        } else {
                            failureCount += 1
                            failedActions.add("$normalizedAction ${response.code}")
                            done = true
                        }
                    }
                } catch (e: Exception) {
                    failureCount += 1
                    failedActions.add("$normalizedAction error")
                    Log.e(TAG, "Device request failed: $normalizedAction", e)
                    done = true
                }
            }

            if (index < actions.lastIndex) {
                delay(actionGapMs(normalizedAction))
            }
        }

        return DeviceControlExecutionResult(
            successCount = successCount,
            failureCount = failureCount,
            totalCount = actions.size,
            failedActions = failedActions
        )
    }

    private fun resolveUrl(action: String): String {
        return when {
            action.startsWith("http://") || action.startsWith("https://") -> action
            action.startsWith("/") -> "$baseUrl$action"
            else -> "$baseUrl/$action"
        }
    }

    private fun sanitizeActions(actions: List<String>): List<String> {
        return actions.mapNotNull { action ->
            val trimmed = action.trim()
            if (isSupportedAction(trimmed)) {
                trimmed
            } else {
                Log.w(TAG, "Ignored unsupported device action: $trimmed")
                null
            }
        }.distinct()
    }

    private fun isSupportedAction(action: String): Boolean {
        val path = actionPathForValidation(action) ?: return false
        if (path == "/api/v1/ping" || path == "/health") {
            return true
        }

        val mainPath = path.removePrefix("/api/v1")
        if (Regex("^/main/img([1-9]|1[0-6])$").matches(mainPath)) {
            return true
        }
        if (Regex("^/main/(tf|min|brightness)(/\\d+)?$").matches(mainPath)) {
            return true
        }
        return mainPath in supportedMainPaths
    }

    private fun actionPathForValidation(action: String): String? {
        return try {
            val uriText = when {
                action.startsWith("http://") || action.startsWith("https://") -> action
                action.startsWith("/") -> "http://placeholder$action"
                else -> "http://placeholder/$action"
            }
            URI(uriText).path
        } catch (_: Exception) {
            null
        }
    }

    private fun isBusyResponse(body: String): Boolean {
        return runCatching {
            val json = JSONObject(body)
            json.optInt("code", 0) == 1 && json.optString("msg").contains("busy", ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun shouldTryDiscovery(result: DeviceControlExecutionResult): Boolean {
        if (result.totalCount == 0 || result.successCount > 0 || result.failureCount != result.totalCount) {
            return false
        }
        return result.failedActions.none { it.endsWith(" busy") }
    }

    private fun actionGapMs(action: String): Long {
        return when {
            action.contains("/img") -> modeSwitchGapMs
            action.contains("/air_fry") || action.contains("/bake") || action.contains("/dehydrate") -> modeSwitchGapMs
            else -> requestGapMs
        }
    }

    private fun normalizeActionForExecution(action: String, currentTempUnit: TempUnit): String {
        if (!action.contains("/api/v1/main/tf?value=") && !action.contains("/main/tf?value=")) {
            return action
        }
        return try {
            val uri = URI(if (action.startsWith("http")) action else "http://placeholder$action")
            val path = uri.path ?: return action
            val params = parseQuery(uri.rawQuery.orEmpty())
            val rawValue = params["value"]?.toIntOrNull() ?: return action
            val explicitUnit = when (params["unit"]?.lowercase()) {
                "c" -> TempUnit.C
                "f" -> TempUnit.F
                else -> null
            }
            val inputUnit = explicitUnit ?: currentTempUnit
            val celsius = if (inputUnit == TempUnit.F) {
                fahrenheitToCelsius(rawValue)
            } else {
                rawValue.coerceIn(TEMP_MIN, TEMP_MAX)
            }
            "$path?value=$celsius"
        } catch (_: Exception) {
            action
        }
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) {
            return emptyMap()
        }
        return rawQuery.split("&")
            .mapNotNull { part ->
                val pair = part.split("=", limit = 2)
                if (pair.isEmpty() || pair[0].isBlank()) null else pair[0] to pair.getOrElse(1) { "" }
            }
            .toMap()
    }

    private fun fahrenheitToCelsius(value: Int): Int {
        val converted = ((value - 32) / 1.8).toInt()
        val snapped = ((converted + 2) / 5) * 5
        return snapped.coerceIn(TEMP_MIN, TEMP_MAX)
    }

    private fun fetchCurrentTempUnit(): TempUnit {
        return try {
            val request = Request.Builder().url("$baseUrl/api/v1/main/status").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return TempUnit.C
                }
                val body = response.body?.string().orEmpty()
                val unit = JSONObject(body).optString("temp_unit", "c").lowercase()
                if (unit == "f") TempUnit.F else TempUnit.C
            }
        } catch (_: Exception) {
            TempUnit.C
        }
    }

    companion object {
        private const val TAG = "DeviceControlExecutor"
        private const val TEMP_MIN = 45
        private const val TEMP_MAX = 200
        private val supportedMainPaths = setOf(
            "/main/status",
            "/main/show",
            "/main/set",
            "/main/shutdown",
            "/main/lamp",
            "/main/air_fry",
            "/main/bake",
            "/main/dehydrate",
            "/main/power_on",
            "/main/run",
            "/main/sound/on",
            "/main/sound/off",
            "/main/display/light",
            "/main/display/dark",
            "/main/lang/en",
            "/main/lang/zh",
            "/main/lang/pt",
            "/main/lang/es",
            "/main/lang/jp",
            "/main/temp_unit/f",
            "/main/temp_unit/c",
            "/main/clock/24h",
            "/main/clock/12h",
            "/main/clock/am",
            "/main/clock/pm",
            "/main/standby/digital",
            "/main/standby/clock"
        )
    }
}
