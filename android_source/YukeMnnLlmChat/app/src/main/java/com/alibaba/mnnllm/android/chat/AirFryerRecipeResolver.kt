package com.alibaba.mnnllm.android.chat

import android.content.Context
import android.util.Log
import com.google.gson.Gson

object AirFryerRecipeResolver {
    private const val TAG = "AirFryerRecipeResolver"
    private const val ASSET_PATH = "air_fryer_recipes.json"

    @Volatile
    private var cachedConfig: RecipeConfigFile? = null

    fun resolve(context: Context, food: String, percent: Int): Recommendation? {
        val config = loadConfig(context) ?: return null
        val recipe = config.recipes.firstOrNull { it.food == food } ?: return null
        val clampedPercent = percent.coerceIn(0, 100)
        val smallMax = recipe.smallMaxPercent ?: config.defaultSmallMaxPercent
        val mediumMax = recipe.mediumMaxPercent ?: config.defaultMediumMaxPercent
        val level = when {
            clampedPercent <= smallMax -> PortionLevel.SMALL
            clampedPercent <= mediumMax -> PortionLevel.MEDIUM
            else -> PortionLevel.LARGE
        }
        val profile = when (level) {
            PortionLevel.SMALL -> recipe.small
            PortionLevel.MEDIUM -> recipe.medium
            PortionLevel.LARGE -> recipe.large
        }
        return Recommendation(
            food = food,
            percent = clampedPercent,
            level = level,
            tempC = profile.tempC,
            minutes = profile.minutes,
            tip = recipe.tip
        )
    }

    fun formatChatResponse(baseRecognition: String, recommendation: Recommendation?): String {
        if (recommendation == null) {
            return baseRecognition
        }
        return buildString {
            appendLine("识别结果：${recommendation.food}，占锅面积 ${recommendation.percent}%")
            appendLine("食材份量：${recommendation.level.displayName}")
            appendLine("建议参数：${recommendation.tempC}°C，${recommendation.minutes} 分钟")
            recommendation.tip?.takeIf { it.isNotBlank() }?.let {
                appendLine("提示：$it")
            }
            append("请确认后开始烘烤。")
        }
    }

    private fun loadConfig(context: Context): RecipeConfigFile? {
        cachedConfig?.let { return it }
        return synchronized(this) {
            cachedConfig ?: runCatching {
                context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { reader ->
                    Gson().fromJson(reader, RecipeConfigFile::class.java)
                }
            }.onFailure { error ->
                Log.e(TAG, "Failed to load $ASSET_PATH", error)
            }.getOrNull()?.also {
                cachedConfig = it
            }
        }
    }

    enum class PortionLevel(val displayName: String) {
        SMALL("小份"),
        MEDIUM("中份"),
        LARGE("大份")
    }

    data class Recommendation(
        val food: String,
        val percent: Int,
        val level: PortionLevel,
        val tempC: Int,
        val minutes: Int,
        val tip: String?
    )

    private data class RecipeConfigFile(
        val version: Int,
        val defaultSmallMaxPercent: Int,
        val defaultMediumMaxPercent: Int,
        val recipes: List<Recipe>
    )

    private data class Recipe(
        val food: String,
        val smallMaxPercent: Int?,
        val mediumMaxPercent: Int?,
        val small: CookProfile,
        val medium: CookProfile,
        val large: CookProfile,
        val tip: String?
    )

    private data class CookProfile(
        val tempC: Int,
        val minutes: Int
    )
}
