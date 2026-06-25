package com.alibaba.mnnllm.android.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.alibaba.mnnllm.android.MNN
import java.io.File

object FoodSegPercentDetector {
    private const val TAG = "FoodSegPercentDetector"
    private const val ASSET_PATH = "food16_seg/food16_yoloseg_best.mnn"
    private const val MODEL_FILE_NAME = "food16_yoloseg_best.mnn"

    private val labels = listOf(
        "烤鸡",
        "鸡腿",
        "鸡翅",
        "薯条",
        "土豆块",
        "牛排",
        "培根",
        "肉",
        "虾",
        "鱼",
        "烤肠",
        "糕点",
        "蔬菜",
        "排骨",
        "披萨",
        "洋葱圈"
    )

    fun detect(context: Context, imageUri: Uri): Result? {
        return try {
            val modelPath = ensureModelFile(context).absolutePath
            val bitmap = decodeBitmap(context, imageUri) ?: return null
            val output = MNN.nativeDetectFoodSeg(modelPath, bitmap) ?: return null
            if (output.size < 5) {
                Log.w(TAG, "native output too short: ${output.size}")
                return null
            }
            val classIndex = output[0].toInt()
            val confidence = output[1].coerceIn(0f, 1f)
            val percent = output[2].coerceIn(0f, 100f)
            val unionDetections = output.getOrNull(9)?.toInt()?.coerceAtLeast(0) ?: 1
            val label = labels.getOrNull(classIndex) ?: return null
            Log.d(
                TAG,
                "YOLO originalLabel=$label confidence=$confidence unionPercent=$percent unionDetections=$unionDetections"
            )
            Result(label, confidence, percent, unionDetections)
        } catch (error: Throwable) {
            Log.e(TAG, "YOLO-seg food detection failed", error)
            null
        }
    }

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap? {
        val source = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: return null
        return if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    private fun ensureModelFile(context: Context): File {
        val dir = File(context.filesDir, "food16_seg")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val dst = File(dir, MODEL_FILE_NAME)
        val assetSize = context.assets.open(ASSET_PATH).use { it.available().toLong() }
        if (!dst.exists() || dst.length() != assetSize) {
            context.assets.open(ASSET_PATH).use { input ->
                dst.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
        return dst
    }

    data class Result(
        val label: String,
        val confidence: Float,
        val percent: Float,
        val unionDetections: Int
    ) {
        val roundedPercent: Int = percent.toInt().coerceIn(0, 100)

        fun toResponse(): String {
            return "$label,${roundedPercent}%"
        }
    }
}
