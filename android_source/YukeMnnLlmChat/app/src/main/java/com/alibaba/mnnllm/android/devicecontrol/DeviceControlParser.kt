package com.alibaba.mnnllm.android.devicecontrol

import org.json.JSONObject
import java.util.Locale

data class DeviceControlCommand(
    val actions: List<String>,
    val summary: String
)

object DeviceControlParser {
    private const val TEMP_MIN = 45
    private const val TEMP_MAX = 200
    private const val TIME_MIN = 1
    private const val TIME_MAX = 60

    private val controlKeywords = listOf(
        "开机", "关机", "息屏", "启动", "开始", "运行", "设置", "调到", "切换",
        "温度", "时间", "分钟", "灯光", "声音", "静音", "亮度", "摄氏", "华氏",
        "空气炸", "烘焙", "风干", "菜单", "烤鸡", "鸡腿", "鸡翅", "薯条",
        "土豆", "牛排", "培根", "虾", "鱼", "烤肠", "糕点", "蔬菜", "排骨",
        "披萨", "洋葱圈"
    )

    fun isLikelyControlRequest(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val command = parseCommand(text) ?: return false
        if (command.actions.isEmpty()) return false
        return controlKeywords.any { text.contains(it) }
    }

    fun parseCommand(content: String?): DeviceControlCommand? {
        if (content.isNullOrBlank()) return null
        val actions = mutableListOf<String>()
        val summary = mutableListOf<String>()
        val jsonObject = extractJsonObject(content)

        if (jsonObject != null) {
            parseJsonActions(jsonObject, actions, summary)
        }
        parsePlainTextActions(content, actions, summary)

        val distinctActions = orderActionsForExecution(actions.distinct())
        if (distinctActions.isEmpty()) return null
        return DeviceControlCommand(
            actions = distinctActions,
            summary = summary.distinct().ifEmpty { distinctActions }.joinToString("、")
        )
    }

    fun buildCookActions(tempC: Int, minutes: Int, start: Boolean = true): List<String> {
        return buildCookActions(null, tempC, minutes, start)
    }

    fun buildCookActions(food: String?, tempC: Int, minutes: Int, start: Boolean = true): List<String> {
        val actions = mutableListOf<String>()
        foodAction(food)?.let { actions.add(it) }
        actions.addAll(
            listOf(
                "/api/v1/main/tf?value=${tempC.coerceIn(TEMP_MIN, TEMP_MAX)}&unit=c",
                "/api/v1/main/min?value=${minutes.coerceIn(TIME_MIN, TIME_MAX)}"
            )
        )
        if (start) {
            actions.add("/api/v1/main/run")
        }
        return actions
    }

    private fun orderActionsForExecution(actions: List<String>): List<String> {
        if (!actions.any { it.substringBefore("?").endsWith("/run") }) {
            return actions
        }
        return actions.withIndex()
            .sortedWith(compareBy({ actionPriority(it.value) }, { it.index }))
            .map { it.value }
    }

    private fun actionPriority(action: String): Int {
        val path = action.substringBefore("?")
        return when {
            Regex(".*/img\\d+$").matches(path) -> 0
            path.endsWith("/air_fry") || path.endsWith("/bake") || path.endsWith("/dehydrate") -> 0
            path.endsWith("/tf") || path.endsWith("/min") -> 1
            path.endsWith("/run") -> 2
            else -> 1
        }
    }

    private fun parseJsonActions(
        jsonObject: JSONObject,
        actions: MutableList<String>,
        summary: MutableList<String>
    ) {
        val actionArray = jsonObject.optJSONArray("actions")
        if (actionArray != null) {
            for (index in 0 until actionArray.length()) {
                appendMappedAction(actionArray.optString(index), actions, summary)
            }
        }
        appendMappedAction(jsonObject.optString("action"), actions, summary)
        appendMappedAction(jsonObject.optString("control"), actions, summary)
        appendFoodAction(
            jsonObject.optString("food")
                .ifBlank { jsonObject.optString("ingredient") }
                .ifBlank { jsonObject.optString("recipe") },
            actions,
            summary
        )

        readIntField(jsonObject, "temperature", "temp", "degree")?.let {
            val unit = normalizeUnit(
                jsonObject.optString("temperature_unit")
                    .ifBlank { jsonObject.optString("temp_unit") }
                    .ifBlank { jsonObject.optString("unit") }
            )
            actions.add(buildTempAction(it, unit))
            summary.add("温度${normalizeTemp(it, unit)}℃")
        }
        readIntField(jsonObject, "time", "minutes", "minute", "min")?.let {
            actions.add("/api/v1/main/min?value=${it.coerceIn(TIME_MIN, TIME_MAX)}")
            summary.add("时间${it.coerceIn(TIME_MIN, TIME_MAX)}分钟")
        }
        readIntField(jsonObject, "brightness", "bright")?.let {
            actions.add("/api/v1/main/brightness?value=${it.coerceIn(0, 100)}")
            summary.add("亮度${it.coerceIn(0, 100)}%")
        }
    }

    private fun parsePlainTextActions(
        content: String,
        actions: MutableList<String>,
        summary: MutableList<String>
    ) {
        val text = content.lowercase(Locale.getDefault())
        val mapped = when {
            text.contains("开机") -> "开机" to "/api/v1/main/power_on"
            text.contains("关机") || text.contains("息屏") -> "关机" to "/api/v1/main/shutdown"
            text.contains("声音开") || text.contains("打开声音") || text.contains("取消静音") -> "声音开" to "/api/v1/main/sound/on"
            text.contains("声音关") || text.contains("关闭声音") || text.contains("静音") -> "声音关" to "/api/v1/main/sound/off"
            text.contains("灯光") || text.contains("照明") || text.contains("开灯") || text.contains("关灯") -> "灯光" to "/api/v1/main/lamp"
            text.contains("空气炸") -> "空气炸" to "/api/v1/main/air_fry"
            text.contains("烘焙") -> "烘焙" to "/api/v1/main/bake"
            text.contains("风干") || text.contains("脱水") -> "风干" to "/api/v1/main/dehydrate"
            text.contains("菜单") || text.contains("显示") -> "菜单" to "/api/v1/main/show"
            text.contains("设置") && !containsValueAction(text) -> "设置" to "/api/v1/main/set"
            text.contains("启动") || text.contains("运行") || text == "开始" || text.contains("开始烘烤") -> "启动" to "/api/v1/main/run"
            else -> null
        }
        if (mapped != null) {
            summary.add(mapped.first)
            actions.add(mapped.second)
        }

        appendFoodAction(content, actions, summary)
        appendValueActionsFromText(content, actions, summary)
    }

    private fun appendMappedAction(
        rawAction: String,
        actions: MutableList<String>,
        summary: MutableList<String>
    ) {
        if (rawAction.isBlank()) return
        if (rawAction.startsWith("/")) {
            actions.add(rawAction)
            summary.add(rawAction)
            return
        }
        mapAction(rawAction)?.let {
            actions.add(it.second)
            summary.add(it.first)
        }
    }

    private fun mapAction(rawAction: String): Pair<String, String>? {
        val key = rawAction.trim().lowercase(Locale.getDefault())
        return when (key) {
            "shutdown", "main_shutdown", "关机", "息屏" -> "关机" to "/api/v1/main/shutdown"
            "power_on", "开机" -> "开机" to "/api/v1/main/power_on"
            "run", "启动", "开始", "开始运行" -> "启动" to "/api/v1/main/run"
            "show", "菜单", "显示菜单" -> "菜单" to "/api/v1/main/show"
            "set", "设置" -> "设置" to "/api/v1/main/set"
            "lamp", "灯光", "照明" -> "灯光" to "/api/v1/main/lamp"
            "sound_on", "声音开", "打开声音" -> "声音开" to "/api/v1/main/sound/on"
            "sound_off", "声音关", "关闭声音", "静音" -> "声音关" to "/api/v1/main/sound/off"
            "air_fry", "airfry", "空气炸" -> "空气炸" to "/api/v1/main/air_fry"
            "bake", "烘焙" -> "烘焙" to "/api/v1/main/bake"
            "dehydrate", "风干", "脱水" -> "风干" to "/api/v1/main/dehydrate"
            "temp_unit_c", "摄氏度", "摄氏" -> "摄氏度" to "/api/v1/main/temp_unit/c"
            "temp_unit_f", "华氏度", "华氏" -> "华氏度" to "/api/v1/main/temp_unit/f"
            else -> null
        }
    }

    private fun appendFoodAction(
        content: String?,
        actions: MutableList<String>,
        summary: MutableList<String>
    ) {
        val food = content.orEmpty()
        val action = foodAction(food) ?: return
        actions.add(action)
        summary.add("食材${foodName(food)}")
    }

    private fun foodAction(food: String?): String? {
        val normalized = food.orEmpty().trim().lowercase(Locale.getDefault())
        if (normalized.isBlank()) return null
        val index = when {
            containsAny(normalized, "烤鸡", "整鸡", "whole chicken", "roast chicken", "chicken") &&
                !containsAny(normalized, "鸡翅", "翅", "wing") &&
                !containsAny(normalized, "鸡腿", "腿", "drumstick") -> 1
            containsAny(normalized, "鸡腿", "drumstick") -> 2
            containsAny(normalized, "鸡翅", "翅", "wing") -> 3
            containsAny(normalized, "薯条", "french fries", "fries") -> 4
            containsAny(normalized, "土豆块", "土豆", "马铃薯", "potato blocks", "potato") -> 5
            containsAny(normalized, "牛排", "steak") -> 6
            containsAny(normalized, "培根", "bacon") -> 7
            containsAny(normalized, "肉", "meat") -> 8
            containsAny(normalized, "虾", "shrimp", "prawn") -> 9
            containsAny(normalized, "鱼", "fish", "salmon") -> 10
            containsAny(normalized, "烤肠", "香肠", "sausage") -> 11
            containsAny(normalized, "糕点", "蛋糕", "cake", "pastry") -> 12
            containsAny(normalized, "蔬菜", "veggie", "vegetable") -> 13
            containsAny(normalized, "排骨", "ribs") -> 14
            containsAny(normalized, "披萨", "pizza") -> 15
            containsAny(normalized, "洋葱圈", "onion rings") -> 16
            else -> null
        }
        return "/api/v1/main/img$index"
    }

    private fun foodName(food: String): String {
        val normalized = food.trim()
        return when {
            containsAny(normalized, "烤鸡", "整鸡", "whole chicken", "roast chicken", "chicken") &&
                !containsAny(normalized, "鸡翅", "翅", "wing") &&
                !containsAny(normalized, "鸡腿", "腿", "drumstick") -> "烤鸡"
            containsAny(normalized, "鸡腿", "drumstick") -> "鸡腿"
            containsAny(normalized, "鸡翅", "翅", "wing") -> "鸡翅"
            containsAny(normalized, "薯条", "french fries", "fries") -> "薯条"
            containsAny(normalized, "土豆块", "土豆", "马铃薯", "potato blocks", "potato") -> "土豆块"
            containsAny(normalized, "牛排", "steak") -> "牛排"
            containsAny(normalized, "培根", "bacon") -> "培根"
            containsAny(normalized, "肉", "meat") -> "肉"
            containsAny(normalized, "虾", "shrimp", "prawn") -> "虾"
            containsAny(normalized, "鱼", "fish", "salmon") -> "鱼"
            containsAny(normalized, "烤肠", "香肠", "sausage") -> "烤肠"
            containsAny(normalized, "糕点", "蛋糕", "cake", "pastry") -> "糕点"
            containsAny(normalized, "蔬菜", "veggie", "vegetable") -> "蔬菜"
            containsAny(normalized, "排骨", "ribs") -> "排骨"
            containsAny(normalized, "披萨", "pizza") -> "披萨"
            containsAny(normalized, "洋葱圈", "onion rings") -> "洋葱圈"
            else -> normalized
        }
    }

    private fun containsAny(text: String, vararg keys: String): Boolean {
        return keys.any { text.contains(it, ignoreCase = true) }
    }

    private fun appendValueActionsFromText(
        content: String,
        actions: MutableList<String>,
        summary: MutableList<String>
    ) {
        val normalized = content.lowercase(Locale.getDefault())
        Regex("(\\d{2,3})\\s*(°f|℉|华氏度|华氏|°c|℃|摄氏度|摄氏|度|c|f)")
            .find(normalized)
            ?.let { match ->
                val rawValue = match.groupValues[1].toIntOrNull() ?: return@let
                val unit = normalizeUnit(match.groupValues[2])
                val normalizedTemp = normalizeTemp(rawValue, unit)
                actions.add(buildTempAction(rawValue, unit))
                summary.add("温度${normalizedTemp}℃")
            }
        Regex("(\\d{1,3})\\s*(分钟|分|min|m)")
            .find(normalized)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?.let {
                val minutes = it.coerceIn(TIME_MIN, TIME_MAX)
                actions.add("/api/v1/main/min?value=$minutes")
                summary.add("时间${minutes}分钟")
            }
        Regex("(亮度\\s*(\\d{1,3}))|((\\d{1,3})\\s*(%|百分比))")
            .find(normalized)
            ?.let { match ->
                val value = match.groupValues.getOrNull(2)?.toIntOrNull()
                    ?: match.groupValues.getOrNull(4)?.toIntOrNull()
                    ?: return@let
                val brightness = value.coerceIn(0, 100)
                actions.add("/api/v1/main/brightness?value=$brightness")
                summary.add("亮度$brightness%")
            }
    }

    private fun buildTempAction(value: Int, unit: String?): String {
        val normalizedValue = if (unit == "f") {
            value.coerceIn(113, 392)
        } else {
            value.coerceIn(TEMP_MIN, TEMP_MAX)
        }
        return if (unit != null) {
            "/api/v1/main/tf?value=$normalizedValue&unit=$unit"
        } else {
            "/api/v1/main/tf?value=$normalizedValue"
        }
    }

    private fun normalizeTemp(value: Int, unit: String?): Int {
        return if (unit == "f") {
            val converted = ((value - 32) / 1.8).toInt()
            val snapped = ((converted + 2) / 5) * 5
            snapped.coerceIn(TEMP_MIN, TEMP_MAX)
        } else {
            value.coerceIn(TEMP_MIN, TEMP_MAX)
        }
    }

    private fun normalizeUnit(raw: String?): String? {
        val unit = raw.orEmpty().trim().lowercase(Locale.getDefault())
        return when {
            unit.contains("f") || unit.contains("华氏") || unit.contains("℉") -> "f"
            unit.contains("c") || unit.contains("摄氏") || unit.contains("℃") || unit.contains("度") -> "c"
            else -> null
        }
    }

    private fun containsValueAction(text: String): Boolean {
        return text.contains("温度") || text.contains("时间") || text.contains("分钟") ||
            text.contains("度") || text.contains("亮度")
    }

    private fun readIntField(jsonObject: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!jsonObject.has(key)) continue
            val intValue = jsonObject.optInt(key, Int.MIN_VALUE)
            if (intValue != Int.MIN_VALUE) return intValue
            jsonObject.optString(key).toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun extractJsonObject(content: String): JSONObject? {
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(content.substring(start, end + 1)) }.getOrNull()
    }
}
