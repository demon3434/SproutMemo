package com.sproutmemo.android.data.local

import java.util.concurrent.atomic.AtomicLong

/**
 * 并发会话代际门控：每次登出/切号/切服原子重置前后递增代际号，
 * 避免刷新令牌或延迟响应回写覆盖新会话或已清空状态。
 */
object SessionGenerationGate {
    private val generation = AtomicLong(1L)

    fun currentGeneration(): Long = generation.get()

    fun advanceGeneration(): Long = generation.incrementAndGet()

    fun isCurrent(capturedGeneration: Long): Boolean = generation.get() == capturedGeneration
}

