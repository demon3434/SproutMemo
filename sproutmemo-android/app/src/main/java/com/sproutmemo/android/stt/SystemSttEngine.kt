package com.sproutmemo.android.stt

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.sproutmemo.android.data.remote.DiagnosticLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Android built-in speech recognition fallback sandbox with 6 safeguards:
 * 1. Dual service availability pre-check
 * 2. Background-only service binding (never launches external activity)
 * 3. Main.immediate thread execution
 * 4. 3.5s stop-timeout watchdog
 * 5. Immediate destroy() on stop/cancel
 * 6. Partial result preservation on timeout/no-match
 */
class SystemSttEngine(
    private val context: Context
) {
    companion object {
        private const val TAG = "SystemSttEngine"
        private const val STOP_WATCHDOG_MS = 3500L
    }

    private var recognizer: SpeechRecognizer? = null
    private var resultDeferred: CompletableDeferred<Result<String>>? = null
    @Volatile
    private var latestPartialText: String = ""

    private val _amplitudeFlow = MutableStateFlow(0f)
    val amplitudeFlow: StateFlow<Float> = _amplitudeFlow.asStateFlow()

    fun isAvailable(): Boolean {
        return try {
            val apiAvailable = SpeechRecognizer.isRecognitionAvailable(context)
            if (!apiAvailable) return false
            val serviceIntent = Intent(RecognitionService.SERVICE_INTERFACE)
            val resolveList = context.packageManager.queryIntentServices(serviceIntent, 0)
            resolveList.isNotEmpty()
        } catch (e: Throwable) {
            DiagnosticLogger.log(TAG, "W", "系统语音可用性预检异常: ${e.message}")
            false
        }
    }

    suspend fun startListening(): Boolean = withContext(Dispatchers.Main.immediate) {
        destroyInternal()
        if (!isAvailable()) {
            DiagnosticLogger.log(TAG, "W", "当前手机系统未内置兼容的 RecognitionService")
            return@withContext false
        }

        latestPartialText = ""
        _amplitudeFlow.value = 0f
        val deferred = CompletableDeferred<Result<String>>()
        resultDeferred = deferred

        return@withContext try {
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    DiagnosticLogger.log(TAG, "I", "系统语音服务已就绪")
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _amplitudeFlow.value = norm
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _amplitudeFlow.value = 0f
                }

                override fun onError(error: Int) {
                    _amplitudeFlow.value = 0f
                    val partial = latestPartialText.trim()
                    if (partial.isNotEmpty() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        deferred.complete(Result.success(partial))
                    } else if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        deferred.complete(Result.success(""))
                    } else {
                        deferred.complete(Result.failure(RuntimeException(mapErrorMessage(error))))
                    }
                }

                override fun onResults(results: Bundle?) {
                    _amplitudeFlow.value = 0f
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    val finalTxt = best.ifEmpty { latestPartialText.trim() }
                    deferred.complete(Result.success(finalTxt))
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val part = matches?.firstOrNull()?.trim().orEmpty()
                    if (part.isNotEmpty()) {
                        latestPartialText = part
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.CHINA.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }
            sr.startListening(intent)
            true
        } catch (e: Throwable) {
            DiagnosticLogger.log(TAG, "E", "启动系统语音服务失败: ${e.message}", e)
            destroyInternal()
            false
        }
    }

    suspend fun stopAndAwaitResult(): Result<String> = withContext(Dispatchers.Main.immediate) {
        val deferred = resultDeferred
        val sr = recognizer
        if (sr == null || deferred == null) {
            destroyInternal()
            return@withContext Result.success("")
        }

        try {
            sr.stopListening()
        } catch (e: Throwable) {
            DiagnosticLogger.log(TAG, "W", "stopListening 异常: ${e.message}")
        }

        val outcome = withTimeoutOrNull(STOP_WATCHDOG_MS) {
            deferred.await()
        }

        val fallbackPartial = latestPartialText.trim()
        destroyInternal()

        if (outcome != null) {
            return@withContext outcome
        }

        DiagnosticLogger.log(TAG, "W", "系统语音服务超过 ${STOP_WATCHDOG_MS}ms 未响应，触发看门狗保护释放")
        return@withContext Result.success(fallbackPartial)
    }

    suspend fun cancel() = withContext(Dispatchers.Main.immediate) {
        resultDeferred?.complete(Result.success(""))
        destroyInternal()
    }

    private fun destroyInternal() {
        _amplitudeFlow.value = 0f
        latestPartialText = ""
        resultDeferred = null
        val sr = recognizer
        recognizer = null
        if (sr != null) {
            try { sr.cancel() } catch (_: Throwable) {}
            try { sr.destroy() } catch (_: Throwable) {}
        }
    }

    private fun mapErrorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "系统语音服务网络连接异常，建议在设置中下载启用离线语音模型"
        SpeechRecognizer.ERROR_AUDIO -> "系统语音服务无法访问麦克风"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "系统语音服务繁忙，请稍候再试"
        SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_SERVER ->
            "当前手机系统语音服务响应异常，建议在设置中切换为离线语音模型"
        else -> "系统语音识别不可用 (错误码: $code)，建议切换为离线语音模型"
    }
}

