package com.sproutmemo.android.stt

import android.content.Context
import com.sproutmemo.android.data.remote.ApiClient

/**
 * Lightweight singleton holder for SproutMemo's on-device STT components (no Hilt).
 */
object SproutSttHolder {

    @Volatile
    private var modelManager: SttModelManager? = null

    @Volatile
    private var coordinator: SttCoordinator? = null

    private var pcmRecorder: PcmAudioRecorder? = null
    private var localEngine: LocalSherpaEngine? = null
    private var systemEngine: SystemSttEngine? = null

    fun getModelManager(context: Context): SttModelManager {
        return modelManager ?: synchronized(this) {
            modelManager ?: buildModelManager(context.applicationContext).also { modelManager = it }
        }
    }

    fun getCoordinator(context: Context): SttCoordinator {
        return coordinator ?: synchronized(this) {
            val appCtx = context.applicationContext
            val mgr = getModelManager(appCtx)
            coordinator ?: SttCoordinator(
                modelManager = mgr,
                pcmAudioRecorder = pcmRecorder ?: PcmAudioRecorder().also { pcmRecorder = it },
                localSherpaEngine = localEngine ?: LocalSherpaEngine().also { localEngine = it },
                systemSttEngine = systemEngine ?: SystemSttEngine(appCtx).also { systemEngine = it }
            ).also { coordinator = it }
        }
    }

    private fun buildModelManager(appCtx: Context): SttModelManager {
        val tokenManager = ApiClient.getTokenManager(appCtx)
        val sys = systemEngine ?: SystemSttEngine(appCtx).also { systemEngine = it }
        val local = localEngine ?: LocalSherpaEngine().also { localEngine = it }
        return SttModelManager(
            context = appCtx,
            tokenManager = tokenManager,
            systemSttEngine = sys,
            localSherpaEngine = local
        )
    }
}

