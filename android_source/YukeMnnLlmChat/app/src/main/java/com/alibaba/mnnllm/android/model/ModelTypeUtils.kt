// Created by ruoyi.sjd on 2024/12/25.
// Copyright (c) 2024 Alibaba Group Holding Limited All rights reserved.
package com.alibaba.mnnllm.android.model

import java.io.File
import java.util.Locale
import com.alibaba.mnnllm.android.modelist.ModelListManager

object ModelTypeUtils {

    fun isAudioModel(modelId: String): Boolean {
        return modelId.lowercase(Locale.getDefault()).contains("audio") || isOmni(modelId)
                || ModelListManager.isAudioModel(modelId)
    }

    fun isMultiModalModel(modelName: String): Boolean {
        return isAudioModel(modelName) || isVisualModel(modelName) || isDiffusionModel(modelName) || isOmni(modelName)
    }

    fun isQnnModel(modelId: String): Boolean {
        val normalizedId = modelId.lowercase(Locale.getDefault())
        if (modelId.startsWith("local/") && normalizedId.contains("qnn")) {
            return true
        }
        val tags = ModelListManager.getModelTags(modelId)
        if (isQnnModel(tags)) {
            return true
        }
        return false;
    }

    fun isDiffusionModel(modelName: String): Boolean {
        val lower = modelName.lowercase(Locale.getDefault())
        return lower.contains("stable-diffusion") || lower.contains("sana")
    }

    fun isSanaModel(modelName: String): Boolean {
        return modelName.lowercase(Locale.getDefault()).contains("sana")
    }

    fun requiresFaceImageInput(modelName: String): Boolean {
        return isSanaModel(modelName)
    }

    fun isVisualModel(modelId: String): Boolean {
        val normalizedId = modelId.lowercase(Locale.getDefault())
        return normalizedId.contains("vl") || isOmni(modelId) ||
                ModelListManager.isVisualModel(modelId) || isSanaModel(modelId) ||
                isLocalVisualModel(modelId, normalizedId)
    }

    private fun isLocalVisualModel(modelId: String, normalizedId: String): Boolean {
        if (
            normalizedId.contains("qwen3.5") ||
            normalizedId.contains("qwen35") ||
            normalizedId.contains("qwen3_5") ||
            normalizedId.contains("food16")
        ) {
            return true
        }

        val localPath = when {
            modelId.startsWith("local/") -> modelId.removePrefix("local/")
            modelId.startsWith("/") -> modelId
            else -> return false
        }
        return try {
            val modelDir = File(localPath)
            File(modelDir, "visual.mnn").exists() ||
                File(modelDir, "visual.mnn.weight").exists() ||
                File(modelDir, "llm_config.json")
                    .takeIf { it.exists() }
                    ?.readText()
                    ?.contains("\"is_visual\"\\s*:\\s*true".toRegex()) == true ||
                File(modelDir, "config.json")
                    .takeIf { it.exists() }
                    ?.readText()
                    ?.contains("\"visual_model\"".toRegex()) == true
        } catch (_: Exception) {
            false
        }
    }

    fun isVideoModel(modelId: String): Boolean {
        return modelId.lowercase(Locale.getDefault()).contains("video") ||
                ModelListManager.isVideoModel(modelId)
    }

    fun isR1Model(modelName: String): Boolean {
        return modelName.lowercase(Locale.getDefault()).contains("deepseek-r1")
    }

    fun isOmni(modelName: String): Boolean {
        return modelName.lowercase(Locale.getDefault()).contains("omni")
    }

    fun isSupportThinkingSwitchByTags(extraTags: List<String>): Boolean {
        return extraTags.any { it.equals("ThinkingSwitch", ignoreCase = true) }
    }

    fun isOpenClWarningByExtraTags(extraTags: List<String>): Boolean {
        return extraTags.any {
            it.equals("opencl_warning", ignoreCase = true) ||
                it.equals("OpenCLWarning", ignoreCase = true)
        }
    }

    fun isQnnModel(tags: List<String>): Boolean {
        return tags.any { it.equals("QNN", ignoreCase = true) }
    }

    fun supportAudioOutput(modelName: String): Boolean {
        return isOmni(modelName)
    }

    /**
     * Check if the model is a TTS (Text-to-Speech) model
     */
    fun isTtsModel(modelName: String): Boolean {
        return modelName.lowercase(Locale.getDefault()).contains("bert-vits") ||
               modelName.lowercase(Locale.getDefault()).contains("tts")
    }

    /**
     * Check if the model is a TTS model based on tags
     */
    fun isTtsModelByTags(tags: List<String>): Boolean {
        return tags.any { it.equals("TTS", ignoreCase = true) }
    }

    /**
     * Check if the model is an ASR (Automatic Speech Recognition) model based on tags
     */
    fun isAsrModelByTags(tags: List<String>): Boolean {
        return tags.any { it.equals("ASR", ignoreCase = true) }
    }

    /**
     * Check if the model is a thinking model based on tags
     */
    fun isThinkingModelByTags(tags: List<String>): Boolean {
        return tags.any { it.equals("Think", ignoreCase = true) }
    }

    /**
     * Check if the model is a visual model based on tags
     */
    fun isVisualModelByTags(tags: List<String>): Boolean {
        return tags.any { it.equals("Vision", ignoreCase = true) }
    }

    /**
     * Check if the model is a video model based on tags
     */
    fun isVideoModelByTags(tags: List<String>): Boolean {
        return tags.any { it.equals("Video", ignoreCase = true) }
    }

    /**
     * Check if the model is an audio model based on tags
     */
    fun isAudioModelByTags(tags: List<String>): Boolean {
        return tags.any { it.equals("Audio", ignoreCase = true) }
    }
}
