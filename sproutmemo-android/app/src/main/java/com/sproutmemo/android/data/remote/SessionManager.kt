package com.sproutmemo.android.data.remote

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 全局 401 会话过期事件总线（带原子防抖，防止并发请求触发多次重登弹窗）。
 */
object SessionManager {
    private val _sessionExpiredEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionExpiredEvent: SharedFlow<Unit> = _sessionExpiredEvent.asSharedFlow()

    private val isHandlingExpired = AtomicBoolean(false)

    fun notifySessionExpired() {
        if (isHandlingExpired.compareAndSet(false, true)) {
            _sessionExpiredEvent.tryEmit(Unit)
        }
    }

    fun resetExpiredFlag() {
        isHandlingExpired.set(false)
    }
}

