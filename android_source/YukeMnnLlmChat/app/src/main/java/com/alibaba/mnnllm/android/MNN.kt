package com.alibaba.mnnllm.android

import android.graphics.Bitmap

object MNN {
    external fun nativeGetVersion(): String
    external fun nativeDetectFoodSeg(modelPath: String, bitmap: Bitmap): FloatArray?

    fun getVersion(): String {
        return nativeGetVersion()
    }

    init {
        System.loadLibrary("mnnllmapp")
    }
}
