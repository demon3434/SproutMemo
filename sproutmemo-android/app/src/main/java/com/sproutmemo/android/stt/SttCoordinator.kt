package com.sproutmemo.android.stt

import com.sproutmemo.android.data.remote.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

enum class SttStartOutcome {
    STARTED,
    FEATURE_DISABLED,
    NO_AVAILABLE_ENGINE,
    DEVICE_START_FAILED
}

/**
 * Unified on-device STT coordinator across local sherpa-onnx offline models and Android SystemSttEngine.
 */
class SttCoordinator(
    private val modelManager: SttModelManager,
    private val pcmAudioRecorder: PcmAudioRecorder,
    private val localSherpaEngine: LocalSherpaEngine,
    private val systemSttEngine: SystemSttEngine
) {
    companion object {
        private const val TAG = "SttCoordinator"
        private const val MIN_PCM_SAMPLES = 4800 // ~0.3s @ 16kHz
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile
    private var activeSessionEngineId: String? = null

    private val _isActiveSessionFlow = MutableStateFlow(false)
    val isActiveSessionFlow: StateFlow<Boolean> = _isActiveSessionFlow.asStateFlow()

    val uiState: StateFlow<SttUiState> = modelManager.uiState

    val liveAmplitudeFlow: StateFlow<Float> = combine(
        pcmAudioRecorder.amplitudeFlow,
        systemSttEngine.amplitudeFlow,
        _isActiveSessionFlow
    ) { pcmAmp, sysAmp, active ->
        if (!active) {
            0f
        } else if (activeSessionEngineId == SttModelManager.ENGINE_SYSTEM) {
            sysAmp
        } else {
            pcmAmp
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), 0f)

    suspend fun prepareForEditor() {
        modelManager.reloadLocalState()
    }

    suspend fun startSession(): SttStartOutcome {
        modelManager.reloadLocalState()
        val state = modelManager.uiState.value
        if (!state.isFeatureEnabled) {
            return SttStartOutcome.FEATURE_DISABLED
        }

        val engineId = state.effectiveEngineId
        if (engineId == SttModelManager.ENGINE_NONE) {
            return SttStartOutcome.NO_AVAILABLE_ENGINE
        }

        return when (engineId) {
            SttModelManager.ENGINE_SYSTEM -> {
                val ok = systemSttEngine.startListening()
                if (ok) {
                    activeSessionEngineId = engineId
                    _isActiveSessionFlow.value = true
                    DiagnosticLogger.log(TAG, "I", "已启动系统自带语音识别会话")
                    SttStartOutcome.STARTED
                } else {
                    SttStartOutcome.DEVICE_START_FAILED
                }
            }

            else -> {
                val modelDir = modelManager.getValidLocalModelDir(engineId)
                    ?: return SttStartOutcome.NO_AVAILABLE_ENGINE
                val ok = pcmAudioRecorder.startRecording()
                if (ok) {
                    activeSessionEngineId = engineId
                    _isActiveSessionFlow.value = true
                    DiagnosticLogger.log(TAG, "I", "已启动手机本地离线模型 ($engineId) 16kHz PCM 采集 (${modelDir.name})")
                    SttStartOutcome.STARTED
                } else {
                    SttStartOutcome.DEVICE_START_FAILED
                }
            }
        }
    }

    suspend fun stopAndTranscribe(): Result<String> {
        val engineId = activeSessionEngineId ?: run {
            _isActiveSessionFlow.value = false
            return Result.success("")
        }
        activeSessionEngineId = null
        _isActiveSessionFlow.value = false

        return when (engineId) {
            SttModelManager.ENGINE_SYSTEM -> systemSttEngine.stopAndAwaitResult()
            else -> transcribeViaLocalSherpa(engineId)
        }
    }

    private suspend fun transcribeViaLocalSherpa(modelId: String): Result<String> = withContext(Dispatchers.IO) {
        val samples = pcmAudioRecorder.stopAndGetSamples()
        if (samples.size < MIN_PCM_SAMPLES) {
            DiagnosticLogger.log(TAG, "I", "本地 PCM 采样过短 (${samples.size} samples)，跳过推理")
            return@withContext Result.failure(TooShortAudioException())
        }
        val modelItem = modelManager.uiState.value.models.firstOrNull { it.id == modelId }
        val engineType = modelItem?.engineType ?: "offline_sensevoice"
        val modelDir = modelManager.getValidLocalModelDir(modelId)
            ?: return@withContext Result.failure(IllegalStateException("本地语音模型文件不存在，请在设置中重新下载"))

        localSherpaEngine.transcribe(
            modelId = modelId,
            engineType = engineType,
            modelDir = modelDir,
            samples = samples
        )
    }

    suspend fun cancelSession() {
        val engineId = activeSessionEngineId
        activeSessionEngineId = null
        _isActiveSessionFlow.value = false
        if (engineId == null) return
        when (engineId) {
            SttModelManager.ENGINE_SYSTEM -> systemSttEngine.cancel()
            else -> pcmAudioRecorder.cancelRecording()
        }
    }
}

class TooShortAudioException : RuntimeException("说话时间太短啦，请长按说话哦～")

