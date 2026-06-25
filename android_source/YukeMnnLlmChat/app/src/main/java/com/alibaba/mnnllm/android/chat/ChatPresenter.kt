// Created by ruoyi.sjd on 2025/5/6.
// Copyright (c) 2024 Alibaba Group Holding Limited All rights reserved.

package com.alibaba.mnnllm.android.chat

import android.text.TextUtils
import android.util.Log
import androidx.lifecycle.lifecycleScope
import com.alibaba.mls.api.ModelItem
import com.alibaba.mnnllm.android.llm.ChatService
import com.alibaba.mnnllm.android.llm.ChatSession
import com.alibaba.mnnllm.api.openai.di.ServiceLocator
import com.alibaba.mnnllm.api.openai.manager.ServerEventManager
import com.alibaba.mnnllm.android.chat.model.ChatDataItem
import com.alibaba.mnnllm.android.chat.model.ChatDataManager
import com.alibaba.mnnllm.android.chat.chatlist.ChatViewHolders
import com.alibaba.mnnllm.android.devicecontrol.DeviceControlExecutor
import com.alibaba.mnnllm.android.devicecontrol.DeviceControlParser
import com.alibaba.mnnllm.android.llm.GenerateProgressListener
import com.alibaba.mnnllm.android.utils.FileUtils
import com.alibaba.mnnllm.android.model.ModelTypeUtils
import com.alibaba.mnnllm.android.model.ModelUtils
import com.alibaba.mnnllm.android.modelsettings.ModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Random

/**
 * ChatPresenter
 */
class ChatPresenter(
    private val chatActivity: ChatActivity,
    private val modelName: String,
    private val modelId: String
) {
    val dateFormat: DateFormat get() = chatActivity.dateFormat!!
    var stopGenerating = false
    private var sessionId: String? = null
    private var sessionName:String? = null
    private var chatDataManager: ChatDataManager? = null
    private lateinit var chatSession: ChatSession
    private val presenterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var generateListener:GenerateListener? = null
    private val additionalListeners = mutableListOf<GenerateListener>()
    
    /**
     * Get LLM session instance
     * Provides safe access to the api.openai module
     * @return LlmSession instance, returns null if chatSession is not initialized or not of LlmSession type
     */
    fun getLlmSession(): com.alibaba.mnnllm.android.llm.LlmSession? {
        return if (::chatSession.isInitialized && chatSession is com.alibaba.mnnllm.android.llm.LlmSession) {
            chatSession as com.alibaba.mnnllm.android.llm.LlmSession
        } else {
            null
        }
    }
    
    /**
     * Get current session ID
     * @return Session ID, returns null if not set
     */
    fun getSessionId(): String? {
        return sessionId
    }
    
    /**
     * Add an additional generate listener for multi-UI updates
     */
    fun addGenerateListener(listener: GenerateListener) {
        additionalListeners.add(listener)
    }
    
    /**
     * Remove an additional generate listener
     */
    fun removeGenerateListener(listener: GenerateListener) {
        additionalListeners.remove(listener)
    }

    init {
        chatDataManager = ChatDataManager.getInstance(chatActivity)
    }

    fun createSession(): ChatSession {
        val intent = chatActivity.intent
        sessionId = intent.getStringExtra("chatSessionId")
        Log.d(TAG, "createSession: received chatSessionId from intent: $sessionId")
        val chatDataItemList: List<ChatDataItem>?
        if (!TextUtils.isEmpty(sessionId)) {
            chatDataItemList = chatDataManager!!.getChatDataBySession(sessionId!!)
            Log.d(TAG, "createSession: queried database, got ${chatDataItemList.size} items for sessionId=$sessionId")
            if (chatDataItemList.isNotEmpty()) {
                sessionName = chatDataItemList[0].text
                Log.d(TAG, "createSession: first item text (sessionName): $sessionName")
            }
            Log.d(TAG, "createSession: loaded ${chatDataItemList.size} history items for sessionId=$sessionId")
        } else {
            chatDataItemList = null
            Log.d(TAG, "createSession: no sessionId provided, starting new session")
        }
        
        val configPath = if (ModelTypeUtils.isDiffusionModel(modelName)) {
            intent.getStringExtra("diffusionDir")
        } else {
            intent.getStringExtra("configFilePath")
        }
        
        Log.d(TAG, "createSession: isDiffusion=${ModelTypeUtils.isDiffusionModel(modelName)}, modelName=$modelName, configPath=$configPath")
        
        if (ModelTypeUtils.isDiffusionModel(modelName) || ModelTypeUtils.isSanaModel(modelName)) {
            val chatService = ChatService.provide()
            chatSession = chatService.createSession(
                modelId, modelName, sessionId, chatDataItemList, configPath, false
            )
        } else {
            val result = ServiceLocator.getLlmRuntimeController().ensureSession(
                modelId = modelId,
                forceReload = false,
                useAppConfig = true,
                configPath = configPath,
                sessionId = sessionId,
                historyList = chatDataItemList,
                deferLoad = true
            )
            if (!result.success || result.session == null) {
                throw IllegalStateException(result.reason ?: "Failed to ensure LLM session")
            }
            chatSession = result.session!!
        }
        sessionId = chatSession.sessionId
        chatSession.setKeepHistory(shouldKeepNativeHistory())
        
        Log.d(TAG, "createSession: created session with sessionId=$sessionId, historySize=${chatSession.getHistory()?.size ?: 0}")
        return chatSession
    }

    fun load() {
        Log.d(TAG, "current SessionId: $sessionId")
        presenterScope.launch {
            Log.d(TAG, "chatSession loading")
            chatActivity.lifecycleScope.launch {
                chatActivity.onLoadingChanged(true)
            }
            try {
                if (chatSession is com.alibaba.mnnllm.android.llm.LlmSession &&
                    (chatSession as com.alibaba.mnnllm.android.llm.LlmSession).isModelLoaded()) {
                    Log.d(TAG, "chatSession already loaded by LlmRuntimeController, skipping load")
                } else {
                    chatSession.load()
                }
                chatActivity.lifecycleScope.launch {
                    chatActivity.onLoadingChanged(false)
                }
                Log.d(TAG, "chatSession loaded")
            } catch (e: IllegalStateException) {
                Log.e(TAG, "Model load failed: ${e.message}", e)
                if (chatSession is com.alibaba.mnnllm.android.llm.LlmSession) {
                    ServiceLocator.getLlmRuntimeController().releaseSession()
                }
                chatActivity.lifecycleScope.launch {
                    chatActivity.onLoadingChanged(false)
                    chatActivity.onModelLoadFailed(e.message ?: "Model load failed")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Model load failed with unexpected error", e)
                if (chatSession is com.alibaba.mnnllm.android.llm.LlmSession) {
                    ServiceLocator.getLlmRuntimeController().releaseSession()
                }
                chatActivity.lifecycleScope.launch {
                    chatActivity.onLoadingChanged(false)
                    chatActivity.onModelLoadFailed(e.message ?: "Model load failed")
                }
            }
        }
    }

    fun reset(onResetSuccess: (newSessionId: String) -> Unit) {
        presenterScope.launch {
            // Don't delete chat data - preserve history for the old session
            // Just reset the session to get a new sessionId
            sessionId = chatSession.reset()
            sessionName = null  // Clear session name for the new session
            chatActivity.lifecycleScope.launch {
                onResetSuccess(sessionId!!)
            }
        }
    }

    private fun submitDiffusionRequest(input: String, userData: ChatDataItem): HashMap<String, Any> {
        val prompt = resolveDiffusionPrompt(input, modelId)
        val diffusionDestPath = FileUtils.generateDestDiffusionFilePath(
            chatActivity,
            sessionId!!
        )
        val imageInputPath = userData.imageUris?.firstOrNull()?.let { 
            FileUtils.getPathForUri(it)
        } ?: ""

        val config = ModelConfig.loadConfig(modelId)
        val steps = config?.diffusionSteps ?: ModelConfig.defaultConfig.diffusionSteps ?: 20
        val seed = if (config?.diffusionSeed != null && config.diffusionSeed!! != -1L) {
            config.diffusionSeed!!.toInt()
        } else {
            Random(System.currentTimeMillis()).nextInt()
        }
        val cfgPrompt = config?.cfgPrompt ?: "Generate high quality image"
        
        return chatSession.generate(
            prompt,
            mapOf(
                "output" to diffusionDestPath,
                "imageInput" to imageInputPath,
                "iterNum" to steps,
                "randomSeed" to seed,
                "cfgPrompt" to cfgPrompt
            )
            , object : GenerateProgressListener {
                override fun onProgress(progress: String?): Boolean {
                    chatActivity.lifecycleScope.launch {
                        this@ChatPresenter.generateListener?.onDiffusionGenerateProgress(progress, diffusionDestPath)
                        additionalListeners.forEach { it.onDiffusionGenerateProgress(progress, diffusionDestPath) }
                    }
                    return false
                }
            }
        )
    }

    private fun submitLlmRequest(
        prompt:String,
        suppressProgress: Boolean = false,
        normalizeFood16: Boolean = false,
        targetSession: ChatSession = chatSession
    ): HashMap<String, Any> {
        val generateResultProcessor =
            GenerateResultProcessor()
        generateResultProcessor.generateBegin()
        val result = targetSession.generate(prompt, mapOf(), object: GenerateProgressListener {
            override fun onProgress(progress: String?): Boolean {
                generateResultProcessor.process(progress)
                if (!suppressProgress) {
                    chatActivity.lifecycleScope.launch {
                        this@ChatPresenter.generateListener?.onLlmGenerateProgress(progress, generateResultProcessor)
                        additionalListeners.forEach { it.onLlmGenerateProgress(progress, generateResultProcessor) }
                    }
                }
                if (stopGenerating) {
                    Log.d(TAG, "stopGenerating requested")
                }
                return stopGenerating
            }
        })
        val rawResponse = generateResultProcessor.getRawResult()
        if (normalizeFood16) {
            val normalizedResponse = normalizeFood16Response(rawResponse)
            Log.d(TAG, "food16 raw_response=$rawResponse normalized=$normalizedResponse")
            result["raw_response"] = rawResponse
            result["food16_recognition"] = true
            result["response"] = normalizedResponse
        } else {
            result["response"] = rawResponse
        }
        return result
    }

    private suspend fun submitRequest(input: String, userData: ChatDataItem): HashMap<String, Any> {
        stopGenerating = false
        val benchMarkResult = try {
            if (shouldUseDeviceControl(userData)) {
                submitDeviceControlRequest(userData)
            } else if (ModelTypeUtils.isDiffusionModel(this.modelName)) {
                submitDiffusionRequest(input, userData)
            } else if (shouldUseFixedYukeTextResponse(userData)) {
                fixedYukeTextResult(userData.text)
            } else {
                val foodRecognition = isYukeFoodRecognitionRequest(userData)
                if (foodRecognition) {
                    submitFoodPercentRequest(userData)
                } else {
                    submitLlmRequest(
                        input,
                        suppressProgress = false,
                        normalizeFood16 = false
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error during generation request", e)
            // Create a basic error result to ensure onGenerateFinished is called
            HashMap<String, Any>().apply {
                put("error", true)
                put("message", e.message ?: "Generation failed")
                put("response", "生成失败，请重试")
            }
        }
        
        chatActivity.lifecycleScope.launch {
            this@ChatPresenter.generateListener?.onGenerateFinished(benchMarkResult)
            additionalListeners.forEach { it.onGenerateFinished(benchMarkResult) }
        }
        return benchMarkResult
    }

    private fun shouldUseDeviceControl(userData: ChatDataItem): Boolean {
        return userData.imageUris.isNullOrEmpty() &&
            userData.videoUri == null &&
            userData.audioUri == null &&
            DeviceControlParser.isLikelyControlRequest(userData.text)
    }

    private suspend fun submitDeviceControlRequest(userData: ChatDataItem): HashMap<String, Any> {
        val command = DeviceControlParser.parseCommand(userData.text)
        if (command == null || command.actions.isEmpty()) {
            return HashMap<String, Any>().apply {
                put("device_control", true)
                put("error", true)
                put("message", "没有识别到可执行的设备控制指令")
                put("response", "没有识别到可执行的设备控制指令")
            }
        }
        val result = DeviceControlExecutor(chatActivity).execute(command.actions)
        return HashMap<String, Any>().apply {
            put("device_control", true)
            put("device_control_success", result.isSuccess)
            put("device_control_success_count", result.successCount)
            put("device_control_total_count", result.totalCount)
            put("device_control_summary", command.summary)
            put("response", result.toChatMessage(command.summary))
        }
    }

    private fun updateSession(sessionId: String, modelId: String?, sessionName: String) {
        chatDataManager!!.addOrUpdateSession(sessionId, modelId)
        chatDataManager!!.updateSessionName(this.sessionId!!, this.sessionName)
    }


    suspend fun requestGenerate(userData: ChatDataItem, generateListener: GenerateListener): HashMap<String, Any> {
        this.generateListener = generateListener
        val prompt = if (isYukeFoodRecognitionRequest(userData)) {
            PromptUtils.generateUserPrompt(userData, FOOD16_PERCENT_PROMPT)
        } else {
            PromptUtils.generateUserPrompt(userData)
        }
        
        // Ensure user input is saved first
        try {
            if (this.sessionName.isNullOrEmpty()) {
                this.sessionName = SessionUtils.generateSessionName(userData)
                updateSession(sessionId!!, modelId, sessionName!!)
            }
            
            // Always save user input to database first
            Log.d(TAG, "requestGenerate: saving user input for sessionId=$sessionId")
            chatDataManager!!.addChatData(sessionId, userData)
            
            this.generateListener?.onGenerateStart()
            additionalListeners.forEach { it.onGenerateStart() }
            
            val result = presenterScope.async {
                return@async submitRequest(prompt, userData)
            }.await()
            
            return result
        } catch (e: Exception) {
            Log.e(TAG, "requestGenerate: Error during request generation", e)
            
            // Still try to save user input even if generation fails
            try {
                if (sessionId != null) {
                    chatDataManager!!.addChatData(sessionId, userData)
                }
            } catch (saveException: Exception) {
                Log.e(TAG, "requestGenerate: Failed to save user input", saveException)
            }
            
            // Return error result
            val errorResult = HashMap<String, Any>().apply {
                put("error", true)
                put("message", e.message ?: "Request generation failed")
                put("response", "生成失败，请重试")
            }
            
            // Still call onGenerateFinished to ensure UI is updated
            this.generateListener?.onGenerateFinished(errorResult)
            additionalListeners.forEach { it.onGenerateFinished(errorResult) }
            
            return errorResult
        }
    }

    fun stopGenerate() {
        stopGenerating = true
    }
    
    /**
     * Default GenerateListener that handles ChatActivity UI updates
     * This ensures all UI callbacks are executed on the main thread
     */
    private inner class DefaultChatActivityListener(private val userData: ChatDataItem) : GenerateListener {
        override fun onGenerateStart() {
            chatActivity.lifecycleScope.launch {
                chatActivity.onGenerateStart(userData)
            }
        }
        
        override fun onLlmGenerateProgress(progress: String?, generateResultProcessor: GenerateResultProcessor) {
            chatActivity.lifecycleScope.launch {
                chatActivity.onLlmGenerateProgress(progress, generateResultProcessor)
            }
        }
        
        override fun onDiffusionGenerateProgress(progress: String?, diffusionDestPath: String?) {
            chatActivity.lifecycleScope.launch {
                chatActivity.onDiffusionGenerateProgress(progress, diffusionDestPath)
            }
        }
        
        override fun onGenerateFinished(benchMarkResult: HashMap<String, Any>) {
            chatActivity.lifecycleScope.launch {
                chatActivity.onGenerateFinished(benchMarkResult)
            }
        }
    }
    
    /**
     * Send a text message - unified method for both regular and voice messages
     * This ensures proper session management and database storage
     */
    suspend fun sendMessage(text: String): HashMap<String, Any> {
        val userData = ChatDataItem(ChatViewHolders.USER)
        userData.text = text
        userData.time = dateFormat.format(java.util.Date())
        return requestGenerate(userData, DefaultChatActivityListener(userData))
    }
    
    /**
     * Send a pre-created ChatDataItem - for more complex message types
     */
    suspend fun sendMessage(userData: ChatDataItem): HashMap<String, Any> {
        return requestGenerate(userData, DefaultChatActivityListener(userData))
    }

    fun destroy() {
        stopGenerate()
        presenterScope.cancel("ChatPresenter destroy")
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                if (::chatSession.isInitialized) {
                    if (chatSession is com.alibaba.mnnllm.android.llm.LlmSession) {
                        if (!ServerEventManager.getInstance().isServerRunning()) {
                            Log.d(TAG, "Final cleanup: Resetting and releasing LlmSession via LlmRuntimeController")
                            chatSession.reset()
                            ServiceLocator.getLlmRuntimeController().releaseSession()
                        } else {
                            Log.d(TAG, "LlmSession kept alive (API running)")
                        }
                    } else {
                        Log.d(TAG, "Final cleanup: Resetting and releasing non-LLM session")
                        chatSession.reset()
                        chatSession.release()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error during final chat session cleanup", e)
            }
        }
    }

    fun saveResponseToDatabase(recentItem: ChatDataItem) {
        try {
            Log.d(TAG, "saveResponseToDatabase: saving response for sessionId=$sessionId")
            this.chatDataManager?.addChatData(sessionId, recentItem)
        } catch (e: Exception) {
            Log.e(TAG, "saveResponseToDatabase: Failed to save response to database for sessionId=$sessionId", e)
        }
    }

    fun setEnableAudioOutput(enable: Boolean) {
        this.chatSession.setEnableAudioOutput(enable)
    }

    /**
     * Switch to a new model while preserving chat history
     */
    fun switchModel(
        newModelItem: ModelItem,
        currentChatHistory: List<ChatDataItem>,
        onSwitchComplete: (ChatSession) -> Unit,
        onSwitchError: (Exception) -> Unit,
        onSessionCreated: (ChatSession) -> Unit
    ) {
        presenterScope.launch {
            try {
                chatActivity.lifecycleScope.launch {
                    chatActivity.onLoadingChanged(true)
                }
                val oldSessionId = sessionId
                destroyCurrentSession()
                val newSession = createNewModelSession(newModelItem, currentChatHistory)
                updateDatabaseForModelSwitch(oldSessionId, newModelItem.modelId!!)
                chatActivity.lifecycleScope.launch {
                    onSessionCreated(newSession)
                }
                if (newSession !is com.alibaba.mnnllm.android.llm.LlmSession ||
                    !(newSession as com.alibaba.mnnllm.android.llm.LlmSession).isModelLoaded()) {
                    newSession.load()
                }
                chatActivity.lifecycleScope.launch {
                    onSwitchComplete(newSession)
                    chatActivity.onLoadingChanged(false)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error switching model", e)
                chatActivity.lifecycleScope.launch {
                    onSwitchError(e)
                    chatActivity.onLoadingChanged(false)
                }
            }
        }
    }
    
    private fun destroyCurrentSession() {
        if (::chatSession.isInitialized) {
            chatSession.reset()
            if (chatSession is com.alibaba.mnnllm.android.llm.LlmSession) {
                ServiceLocator.getLlmRuntimeController().releaseSession()
            } else {
                chatSession.release()
            }
        }
    }
    
    private fun createNewModelSession(newModelItem: ModelItem, currentChatHistory: List<ChatDataItem>): ChatSession {
        val newModelId = newModelItem.modelId!!
        val newModelName = newModelItem.modelName!!
        if (ModelTypeUtils.isDiffusionModel(newModelName) || ModelTypeUtils.isSanaModel(newModelName)) {
            val chatService = ChatService.provide()
            val newConfigPath = ModelUtils.getConfigPathForModel(newModelItem)
            val newSession = chatService.createSession(
                newModelId, newModelName,
                null, currentChatHistory,
                newConfigPath, true
            )
            chatSession = newSession
            sessionId = newSession.sessionId
            chatSession.setKeepHistory(shouldKeepNativeHistory(newModelId, newModelName))
            return newSession
        }
        val newConfigPath = ModelUtils.getConfigPathForModel(newModelItem)
        val result = ServiceLocator.getLlmRuntimeController().ensureSession(
            modelId = newModelId,
            forceReload = true,
            useAppConfig = true,
            configPath = newConfigPath,
            sessionId = null,
            historyList = currentChatHistory,
            deferLoad = true
        )
        if (!result.success || result.session == null) {
            throw IllegalStateException(result.reason ?: "Failed to ensure LLM session for model switch")
        }
        val newSession = result.session!!
        chatSession = newSession
        sessionId = newSession.sessionId
        chatSession.setKeepHistory(shouldKeepNativeHistory(newModelId, newModelName))
        return newSession
    }

    private fun shouldKeepNativeHistory(
        targetModelId: String = modelId,
        targetModelName: String = modelName
    ): Boolean {
        return !isExternalYukeOrLocalModel(targetModelId, targetModelName)
    }

    private fun isExternalYukeOrLocalModel(targetModelId: String, targetModelName: String): Boolean {
        val normalizedId = targetModelId.lowercase()
        val normalizedName = targetModelName.lowercase()
        return normalizedId.startsWith("local/") ||
            normalizedId.contains("qwen3vl-yuke") ||
            normalizedId.contains("yuke") ||
            normalizedId.contains("food16") ||
            normalizedName.contains("yuke") ||
            normalizedName.contains("food16") ||
            normalizedName.contains("昱科")
    }
    
    private fun isYukeFoodRecognitionModel(
        targetModelId: String = modelId,
        targetModelName: String = modelName
    ): Boolean {
        val normalizedId = targetModelId.lowercase()
        val normalizedName = targetModelName.lowercase()
        return normalizedId.contains("food16") ||
            normalizedName.contains("food16") ||
            normalizedId.contains("qwen3vl-yuke") ||
            normalizedName.contains("qwen3vl-yuke") ||
            normalizedId.contains("yuke-food") ||
            normalizedName.contains("yuke-food")
    }

    private fun isYukeFoodRecognitionRequest(userData: ChatDataItem): Boolean {
        return !userData.imageUris.isNullOrEmpty() &&
            userData.audioUri == null &&
            userData.videoUri == null
    }

    private fun shouldUseFixedYukeTextResponse(userData: ChatDataItem): Boolean {
        return isYukeFoodRecognitionModel() &&
            userData.imageUris.isNullOrEmpty() &&
            userData.audioUri == null &&
            userData.videoUri == null
    }

    private fun fixedYukeTextResult(text: String?): HashMap<String, Any> {
        val response = if (isIdentityQuestion(text)) {
            YUKE_IDENTITY_REPLY
        } else {
            YUKE_TEXT_FALLBACK_REPLY
        }
        return HashMap<String, Any>().apply {
            put("response", response)
            put("prompt_len", 0L)
            put("decode_len", 0L)
            put("prefill_time", 0L)
            put("decode_time", 0L)
        }
    }

    private fun isIdentityQuestion(text: String?): Boolean {
        val normalized = text?.lowercase()?.replace("\\s+".toRegex(), "") ?: return false
        return normalized.contains("你是谁") ||
            normalized.contains("你叫什么") ||
            normalized.contains("你的身份") ||
            normalized.contains("介绍一下你") ||
            normalized.contains("whoareyou") ||
            normalized.contains("yourname")
    }

    private fun prepareFoodRecognitionSession(maxNewTokens: Int = 8) {
        val llmSession = chatSession as? com.alibaba.mnnllm.android.llm.LlmSession ?: return
        prepareFoodRecognitionSession(llmSession, maxNewTokens)
    }

    private fun prepareFoodRecognitionSession(
        llmSession: com.alibaba.mnnllm.android.llm.LlmSession,
        maxNewTokens: Int
    ) {
        llmSession.setKeepHistory(false)
        llmSession.clearNativeHistory()
        llmSession.updateMaxNewTokens(maxNewTokens)
        llmSession.updateConfig(
            """{"max_new_tokens":$maxNewTokens,"sampler_type":"greedy","temperature":0.0,"top_k":1,"top_p":1.0,"min_p":0.0}"""
        )
    }

    private fun submitFoodPercentRequest(userData: ChatDataItem): HashMap<String, Any> {
        val imageUri = userData.imageUris?.firstOrNull()
        val classPrompt = PromptUtils.generateUserPrompt(userData, FOOD16_CLASS_PROMPT)
        prepareFoodRecognitionSession()
        val classResult = submitLlmRequest(
            classPrompt,
            suppressProgress = true,
            normalizeFood16 = false
        )
        val classRaw = classResult["raw_response"]?.toString()
            ?: classResult["response"]?.toString()
            ?: ""
        var foodLabel = normalizeFoodLabel(classRaw)
        var classRetryRaw: String? = null

        if (foodLabel == null) {
            val retryPrompt = PromptUtils.generateUserPrompt(userData, FOOD16_CLASS_RETRY_PROMPT)
            prepareFoodRecognitionSession()
            val retryResult = submitLlmRequest(
                retryPrompt,
                suppressProgress = true,
                normalizeFood16 = false
            )
            classRetryRaw = retryResult["raw_response"]?.toString()
                ?: retryResult["response"]?.toString()
                ?: ""
            foodLabel = normalizeFoodLabel(classRetryRaw)
            classResult["class_retry_used"] = true
            classResult["class_retry_raw_response"] = classRetryRaw ?: ""
            classResult["class_retry_response"] = retryResult["response"]?.toString() ?: ""
            Log.d(
                TAG,
                "food16 qwen class retry first_raw=$classRaw retry_raw=$classRetryRaw retry_label=${foodLabel ?: "无法识别"}"
            )
        } else {
            classResult["class_retry_used"] = false
        }

        if (imageUri != null) {
            val segResult = FoodSegPercentDetector.detect(chatActivity, imageUri)
            if (segResult != null) {
                val percentValue = segResult.roundedPercent
                val percentLabel = "$percentValue%"
                val (response, recommendation) = buildFoodCookingResponse(foodLabel, percentValue)
                Log.d(
                    TAG,
                    "food16 final qwen_label=${foodLabel ?: "无法识别"} qwen_raw=$classRaw qwen_retry_raw=${classRetryRaw ?: ""} yolo_original_label=${segResult.label} yolo_confidence=${segResult.confidence} yolo_union_detections=${segResult.unionDetections} yolo_percent=$percentLabel final=$response"
                )
                return classResult.apply {
                    put("response", response)
                    put("raw_response", response)
                    put("class_raw_response", classRaw)
                    put("class_retry_raw_response", classRetryRaw ?: "")
                    put("food16_qwen_label", foodLabel ?: "无法识别")
                    put("food16_recognition", true)
                    put("food16_percent", true)
                    put("food16_yolo_seg", true)
                    put("food16_qwen_class_yolo_percent", true)
                    put("food16_yolo_label_ignored", segResult.label)
                    put("food16_yolo_confidence", segResult.confidence)
                    put("food16_yolo_percent", segResult.percent)
                    put("food16_yolo_union_detections", segResult.unionDetections)
                    putAirFryerRecommendation(this, recommendation)
                }
            }
            Log.w(TAG, "food16 yolo-seg produced no result, fallback to LLM path")
        }

        val dualModelDirs = resolveFoodDualModelDirs()
        if (dualModelDirs != null) {
            try {
                return submitFoodDualModelRequest(userData, dualModelDirs)
            } catch (error: Exception) {
                Log.e(TAG, "food16 dual-model inference failed, fallback to current model", error)
            }
        }

        val labelPercentPrompt = PromptUtils.generateUserPrompt(userData, FOOD16_PERCENT_PROMPT)
        prepareFoodRecognitionSession()
        val labelPercentResult = submitLlmRequest(
            labelPercentPrompt,
            suppressProgress = true,
            normalizeFood16 = true
        )
        val rawResponse = labelPercentResult["raw_response"]?.toString()
            ?: labelPercentResult["response"]?.toString()
        val normalizedResponse = normalizeFood16Response(rawResponse)
        val normalizedFoodLabel = normalizeFoodLabel(normalizedResponse)
        val normalizedPercentValue = percentLabelToValue(
            normalizePercentLabel(normalizeRawText(normalizedResponse))
        )
        val (response, recommendation) = buildFoodCookingResponse(
            foodLabel = normalizedFoodLabel,
            percentValue = normalizedPercentValue,
            fallbackBase = normalizedResponse
        )

        Log.d(TAG, "food16 label_percent raw_response=$rawResponse normalized=$normalizedResponse response=$response")
        return labelPercentResult.apply {
            put("raw_response", rawResponse ?: "")
            put("food16_recognition", true)
            put("food16_percent", true)
            put("food16_label_percent", true)
            put("percent_raw_response", rawResponse ?: "")
            put("response", response)
            putAirFryerRecommendation(this, recommendation)
        }
    }

    private fun submitFoodDualModelRequest(
        userData: ChatDataItem,
        modelDirs: FoodDualModelDirs
    ): HashMap<String, Any> {
        val classPrompt = PromptUtils.generateUserPrompt(userData, FOOD16_CLASS_PROMPT)
        val percentPrompt = PromptUtils.generateUserPrompt(userData, FOOD16_PERCENT_ONLY_PROMPT)
        val primaryWasLoaded = (chatSession as? com.alibaba.mnnllm.android.llm.LlmSession)?.isModelLoaded() == true

        val classResult: HashMap<String, Any>
        val percentResult: HashMap<String, Any>
        var classRaw = ""
        var percentRaw = ""
        try {
            releasePrimaryFoodSession()
            classResult = runTemporaryFoodModel(
                modelDir = modelDirs.classModelDir,
                prompt = classPrompt,
                maxNewTokens = 8
            )
            classRaw = classResult["raw_response"]?.toString()
                ?: classResult["response"]?.toString()
                ?: ""

            percentResult = runTemporaryFoodModel(
                modelDir = modelDirs.percentModelDir,
                prompt = percentPrompt,
                maxNewTokens = 8
            )
            percentRaw = percentResult["raw_response"]?.toString()
                ?: percentResult["response"]?.toString()
                ?: ""
        } finally {
            if (primaryWasLoaded) {
                restorePrimaryFoodSession()
            }
        }

        val foodLabel = normalizeFoodLabel(classRaw)
        val percentLabel = normalizePercentLabel(normalizeRawText(percentRaw))
        val baseResponse = when {
            foodLabel != null && percentLabel != null -> "$foodLabel，$percentLabel"
            foodLabel != null -> foodLabel
            percentLabel != null -> "无法识别，$percentLabel"
            else -> "无法识别"
        }
        val (response, recommendation) = buildFoodCookingResponse(
            foodLabel = foodLabel,
            percentValue = percentLabelToValue(percentLabel),
            fallbackBase = baseResponse
        )

        Log.d(
            TAG,
            "food16 dual class_raw=$classRaw percent_raw=$percentRaw response=$response"
        )

        return aggregateFoodDualResult(
            classResult = classResult,
            percentResult = percentResult,
            response = response,
            classRaw = classRaw,
            percentRaw = percentRaw,
            modelDirs = modelDirs,
            recommendation = recommendation
        )
    }

    private fun runTemporaryFoodModel(
        modelDir: File,
        prompt: String,
        maxNewTokens: Int
    ): HashMap<String, Any> {
        val configFile = File(modelDir, "config.json")
        require(configFile.exists()) { "Food model config not found: ${configFile.absolutePath}" }
        val tempModelId = "local/${modelDir.absolutePath}"
        val tempSessionId = "food_dual_${System.currentTimeMillis()}_${modelDir.name}"
        val tempSession = ChatService.provide().createSession(
            modelId = tempModelId,
            modelName = modelDir.name,
            sessionIdParam = tempSessionId,
            historyList = null,
            configPath = configFile.absolutePath,
            useNewConfig = true,
            useCustomConfig = false
        ) as com.alibaba.mnnllm.android.llm.LlmSession

        return try {
            tempSession.setKeepHistory(false)
            tempSession.load()
            prepareFoodRecognitionSession(tempSession, maxNewTokens)
            submitLlmRequest(
                prompt,
                suppressProgress = true,
                normalizeFood16 = false,
                targetSession = tempSession
            ).apply {
                put("raw_response", this["response"]?.toString() ?: "")
            }
        } finally {
            runCatching {
                tempSession.reset()
                tempSession.release()
            }.onFailure { error ->
                Log.w(TAG, "Failed to release temp food model ${modelDir.name}", error)
            }
        }
    }

    private fun releasePrimaryFoodSession() {
        val llmSession = chatSession as? com.alibaba.mnnllm.android.llm.LlmSession ?: return
        if (!llmSession.isModelLoaded()) {
            return
        }
        ServiceLocator.getLlmRuntimeController().releaseSession()
    }

    private fun restorePrimaryFoodSession() {
        val configPath = ModelUtils.getConfigPathForModel(modelId)
            ?: throw IllegalStateException("Primary model config not found: $modelId")
        val result = ServiceLocator.getLlmRuntimeController().ensureSession(
            modelId = modelId,
            forceReload = true,
            useAppConfig = true,
            configPath = configPath,
            sessionId = sessionId,
            historyList = null,
            deferLoad = true
        )
        if (!result.success || result.session == null) {
            throw IllegalStateException(result.reason ?: "Failed to restore primary food model")
        }
        chatSession = result.session!!
        chatSession.setKeepHistory(shouldKeepNativeHistory())
        chatSession.load()
    }

    private fun resolveFoodDualModelDirs(): FoodDualModelDirs? {
        val currentConfigPath = ModelUtils.getConfigPathForModel(modelId) ?: return null
        val currentDir = File(currentConfigPath).parentFile ?: return null
        val searchRoots = listOfNotNull(currentDir.parentFile, currentDir.parentFile?.parentFile)
            .distinctBy { it.absolutePath }
        val candidates = (listOf(currentDir) + searchRoots.flatMap { root ->
            root.listFiles()
                ?.filter { it.isDirectory && File(it, "config.json").exists() }
                .orEmpty()
        }).distinctBy { it.absolutePath }

        val classDir = candidates
            .filter { isFoodClassModelDir(it) }
            .maxByOrNull { foodClassModelScore(it, currentDir) }
        val percentDir = candidates
            .filter { isFoodPercentModelDir(it) }
            .maxByOrNull { foodPercentModelScore(it, currentDir) }
        if (classDir == null || percentDir == null || classDir.absolutePath == percentDir.absolutePath) {
            Log.d(
                TAG,
                "food16 dual model dirs not ready. current=${currentDir.name}, candidates=${candidates.map { it.name }}"
            )
            return null
        }
        Log.d(TAG, "food16 dual model dirs class=${classDir.absolutePath}, percent=${percentDir.absolutePath}")
        return FoodDualModelDirs(classDir, percentDir)
    }

    private fun isFoodClassModelDir(dir: File): Boolean {
        val name = dir.name.lowercase()
        return name.contains("food16") &&
            !name.contains("percent") &&
            (name.contains("amount") || name.contains("class") || name.contains("v7c"))
    }

    private fun isFoodPercentModelDir(dir: File): Boolean {
        val name = dir.name.lowercase()
        return name.contains("food16") &&
            (name.contains("percent") || name.contains("v10c"))
    }

    private fun foodClassModelScore(dir: File, currentDir: File): Int {
        val name = dir.name.lowercase()
        var score = 0
        if (dir.absolutePath == currentDir.absolutePath) score += 5
        if (name.contains("v7c")) score += 100
        if (name.contains("current-best")) score += 80
        if (name.contains("foodrepair")) score += 40
        if (name.contains("ckpt240")) score += 30
        if (name.contains("amount")) score += 10
        return score
    }

    private fun foodPercentModelScore(dir: File, currentDir: File): Int {
        val name = dir.name.lowercase()
        var score = 0
        if (dir.absolutePath == currentDir.absolutePath) score += 5
        if (name.contains("v10c")) score += 100
        if (name.contains("best-15runs")) score += 80
        if (name.contains("percent")) score += 20
        return score
    }

    private fun aggregateFoodDualResult(
        classResult: HashMap<String, Any>,
        percentResult: HashMap<String, Any>,
        response: String,
        classRaw: String,
        percentRaw: String,
        modelDirs: FoodDualModelDirs,
        recommendation: AirFryerRecipeResolver.Recommendation?
    ): HashMap<String, Any> {
        fun metricLong(name: String): Long {
            val classValue = (classResult[name] as? Number)?.toLong() ?: 0L
            val percentValue = (percentResult[name] as? Number)?.toLong() ?: 0L
            return classValue + percentValue
        }
        return HashMap<String, Any>().apply {
            put("response", response)
            put("raw_response", response)
            put("class_raw_response", classRaw)
            put("percent_raw_response", percentRaw)
            put("food16_recognition", true)
            put("food16_dual_model", true)
            put("food16_class_model", modelDirs.classModelDir.name)
            put("food16_percent_model", modelDirs.percentModelDir.name)
            put("prompt_len", metricLong("prompt_len"))
            put("decode_len", metricLong("decode_len"))
            put("prefill_time", metricLong("prefill_time"))
            put("decode_time", metricLong("decode_time"))
            put("vision_time", metricLong("vision_time"))
            put("audio_time", metricLong("audio_time"))
            putAirFryerRecommendation(this, recommendation)
        }
    }

    private fun buildFoodCookingResponse(
        foodLabel: String?,
        percentValue: Int?,
        fallbackBase: String? = null
    ): Pair<String, AirFryerRecipeResolver.Recommendation?> {
        val base = fallbackBase ?: when {
            foodLabel != null && percentValue != null -> "$foodLabel，$percentValue%"
            foodLabel != null -> foodLabel
            percentValue != null -> "无法识别，$percentValue%"
            else -> "无法识别"
        }
        val recommendation = if (foodLabel != null && percentValue != null) {
            AirFryerRecipeResolver.resolve(chatActivity, foodLabel, percentValue)
        } else {
            null
        }
        return AirFryerRecipeResolver.formatChatResponse(base, recommendation) to recommendation
    }

    private fun putAirFryerRecommendation(
        result: MutableMap<String, Any>,
        recommendation: AirFryerRecipeResolver.Recommendation?
    ) {
        if (recommendation == null) {
            result["air_fryer_recipe_found"] = false
            return
        }
        result["air_fryer_recipe_found"] = true
        result["air_fryer_food"] = recommendation.food
        result["air_fryer_percent"] = recommendation.percent
        result["air_fryer_portion"] = recommendation.level.displayName
        result["air_fryer_temp_c"] = recommendation.tempC
        result["air_fryer_minutes"] = recommendation.minutes
        recommendation.tip?.let { result["air_fryer_tip"] = it }
    }

    private fun normalizeFood16Response(rawResponse: String?): String {
        val normalized = normalizeRawText(rawResponse)
        if (normalized.isEmpty()) {
            return "无法识别"
        }

        val foodLabel = normalizeFoodLabel(normalized)
            ?: return "无法识别"

        val percentLabel = normalizePercentLabel(normalized)
        return if (percentLabel != null) {
            "$foodLabel，$percentLabel"
        } else {
            foodLabel
        }
    }

    private fun normalizeRawText(rawResponse: String?): String {
        return rawResponse
            ?.replace("\\s+".toRegex(), "")
            ?.replace("：", ":")
            ?.replace("，", ",")
            ?.replace("％", "%")
            ?.trim()
            ?: ""
    }

    private fun normalizeFoodLabel(rawResponse: String?): String? {
        val normalized = normalizeRawText(rawResponse)
        if (normalized.isEmpty()) {
            return null
        }
        return FOOD16_LABELS.firstOrNull { normalized == it }
            ?: when {
                FOOD16_WING_ALIASES.any { normalized.contains(it) } -> "鸡翅"
                FOOD16_DRUMSTICK_ALIASES.any { normalized.contains(it) } -> "鸡腿"
                normalized.contains("洋葱") || normalized.contains("ONION", ignoreCase = true) -> "洋葱圈"
                else -> FOOD16_LABELS
            .mapNotNull { label ->
                val index = normalized.indexOf(label)
                if (index >= 0) index to label else null
            }
            .minByOrNull { it.first }
            ?.second
            ?: FOOD16_LABELS.firstOrNull { label -> normalized.contains(label) }
            ?: FOOD16_ENGLISH_LABELS.entries.firstOrNull { (alias, _) ->
                normalized.contains(alias, ignoreCase = true)
            }?.value
            }
    }

    private fun normalizeAmountLabel(normalized: String): String? {
        val amountPart = normalized
            .substringAfter(",", missingDelimiterValue = normalized)
            .substringAfter("份量", missingDelimiterValue = normalized)
            .substringAfter("分量", missingDelimiterValue = normalized)
            .substringAfter("数量", missingDelimiterValue = normalized)
        return when {
            amountPart.contains("少") || amountPart.contains("小份") || amountPart.contains("小") -> "少"
            amountPart.contains("多") || amountPart.contains("大份") || amountPart.contains("大") -> "多"
            amountPart.contains("中") || amountPart.contains("适中") -> "中"
            normalized.contains(",少") || normalized.endsWith("少") -> "少"
            normalized.contains(",多") || normalized.endsWith("多") -> "多"
            normalized.contains(",中") || normalized.endsWith("中") -> "中"
            else -> null
        }
    }

    private fun normalizePercentLabel(normalized: String): String? {
        val percentMatch = Regex("""(\d{1,3})%""").find(normalized)
        val numberText = percentMatch?.groupValues?.getOrNull(1)
            ?: Regex("""百分之(\d{1,3})""").find(normalized)?.groupValues?.getOrNull(1)
            ?: Regex("""^\d{1,3}$""").find(normalized)?.value
            ?: return null
        val value = numberText.toIntOrNull() ?: return null
        if (value < 0 || value > 100) {
            return null
        }
        val rounded = ((value + 2) / 5 * 5).coerceIn(0, 100)
        return "$rounded%"
    }

    private fun percentLabelToValue(percentLabel: String?): Int? {
        return percentLabel
            ?.replace("%", "")
            ?.toIntOrNull()
            ?.coerceIn(0, 100)
    }

    private fun updateDatabaseForModelSwitch(oldSessionId: String?, newModelId: String) {
        if (oldSessionId != null) {
            chatDataManager?.updateSessionModelId(oldSessionId, newModelId)
        }
    }

    private data class FoodDualModelDirs(
        val classModelDir: File,
        val percentModelDir: File
    )
    
    companion object {
        private const val TAG: String = "ChatPresenter"
        private const val FOOD16_PERCENT_PROMPT =
            "识别图中食材类别，并估算食物主体占整张图片面积的百分比。只输出格式：食材名，35%。食材名只能是：烤鸡、鸡腿、鸡翅、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈。百分比按最接近的5%档位输出。不要解释，不要输出少中多，不要输出克数。"
        private const val FOOD16_PERCENT_ONLY_PROMPT =
            "只估算图中食物主体占整张图片面积的百分比。只输出一个百分比，例如35%。百分比按最接近的5%档位输出。不要回答食材名，不要解释，不要输出少中多，不要输出克数。"
        private const val FOOD16_CLASS_PROMPT =
            "看图判断食材类别，只能回答一个中文关键词：烤鸡、鸡腿、鸡翅、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈。不要解释。"
        private const val FOOD16_CLASS_RETRY_PROMPT =
            "重新判断图片中最主要的食材。即使不确定，也必须从这16个中文关键词里选择最接近的一个，只输出一个词：烤鸡、鸡腿、鸡翅、薯条、土豆块、牛排、培根、肉、虾、鱼、烤肠、糕点、蔬菜、排骨、披萨、洋葱圈。不要输出无法识别，不要解释。"
        private const val FOOD16_AMOUNT_PROMPT =
            "只判断食物在画面里的占比，输出少、中、多之一。只有食物明显很小才回答少；食物接近半个画面或中等大小回答中；食物接近铺满画面或数量很多回答多。不要回答食材名，不要解释，不要输出克数。"
        private const val YUKE_IDENTITY_REPLY =
            "我是昱科电子智能空气炸锅小助手，可以帮你识别拍照上传的食物原料。"
        private const val YUKE_TEXT_FALLBACK_REPLY =
            "我是昱科电子智能空气炸锅小助手。请拍摄或选择锅内食材图片，我会返回食材名、锅内占比和建议烘烤温度时间。"
        private val FOOD16_LABELS = listOf(
            "烤鸡", "鸡腿", "鸡翅", "薯条", "土豆块", "牛排", "培根", "肉",
            "虾", "鱼", "烤肠", "糕点", "蔬菜", "排骨", "披萨", "洋葱圈"
        )
        private val FOOD16_WING_ALIASES = listOf(
            "鸡翅", "鸡翼", "鸡中翅", "鸡翅中", "翅中", "中翅", "全翅", "翅根", "翅尖", "鸡翅根",
            "鸡翅尖", "WING", "WINGS"
        )
        private val FOOD16_DRUMSTICK_ALIASES = listOf(
            "大鸡腿", "琵琶腿", "小鸡腿", "鸡小腿", "DRUMSTICK", "DRUMSTICKS"
        )
        private val FOOD16_ENGLISH_LABELS = mapOf(
            "CHICKEN" to "烤鸡",
            "DRUMSTICK" to "鸡腿",
            "WINGS" to "鸡翅",
            "FRIES" to "薯条",
            "POTATOLOCKS" to "土豆块",
            "POTATOWEDGES" to "土豆块",
            "STEAK" to "牛排",
            "BACON" to "培根",
            "MEAT" to "肉",
            "SHRIMP" to "虾",
            "FISH" to "鱼",
            "SAUSAGES" to "烤肠",
            "SAUSAGE" to "烤肠",
            "PASTRY" to "糕点",
            "VEGGIES" to "蔬菜",
            "VEGETABLES" to "蔬菜",
            "RIBS" to "排骨",
            "PIZZA" to "披萨",
            "ONIONRINGS" to "洋葱圈"
        )
        internal fun resolveDiffusionPrompt(input: String, modelId: String): String {
            if (input.isNotBlank()) return input
            return if (ModelTypeUtils.requiresFaceImageInput(modelId)) {
                DEFAULT_SANA_PROMPT
            } else {
                "A cyberpunk cat in neon lights"
            }
        }
    }

    interface GenerateListener {
        fun onDiffusionGenerateProgress(progress: String?, diffusionDestPath: String?)
        fun onGenerateStart()
        fun onGenerateFinished(benchMarkResult: HashMap<String, Any>)
        fun onLlmGenerateProgress(progress: String?, generateResultProcessor: GenerateResultProcessor)
    }
}
