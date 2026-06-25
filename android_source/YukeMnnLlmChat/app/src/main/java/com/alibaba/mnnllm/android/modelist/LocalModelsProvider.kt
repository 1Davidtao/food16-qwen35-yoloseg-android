package com.alibaba.mnnllm.android.modelist

import android.util.Log
import com.alibaba.mls.api.ModelItem
import java.io.File

object LocalModelsProvider {
    private const val VISIBLE_MODEL_DIR = "qwen35-08b-food16-class-v7c-best"
    private const val VISIBLE_MODEL_NAME = "昱科智能助手"

    /**
     * you can add ModelItem.fromLocalModel("Qwen-Omni-7B", "/data/local/tmp/omni_test/model")
     * to load local models
     */
    fun getLocalModels(): MutableList<ModelItem> {
        val result = mutableListOf<ModelItem>()
        try {
            val modelsDir = File("/data/local/tmp/mnn_models/")
            if (modelsDir.exists() && modelsDir.isDirectory) {
                modelsDir.listFiles()?.forEach { modelDir ->
                    if (modelDir.name != VISIBLE_MODEL_DIR) {
                        return@forEach
                    }
                    if (modelDir.isDirectory && File(modelDir, "config.json").exists()) {
                        val modelPath = modelDir.absolutePath
                        val modelId = "local/${modelPath}"
                        val modelItem = ModelItem.fromLocalModel(modelId, modelPath)
                        modelItem.modelName = VISIBLE_MODEL_NAME
                        result.add(modelItem)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("LocalModelsProvider", "Failed to load models from /data/local/tmp/mnn_models/", e)
        }
        return result
    }
}
