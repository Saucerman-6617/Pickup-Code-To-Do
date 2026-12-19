package com.example.pickup.util

import kotlinx.coroutines.CancellationException

/**
 * 与 kotlin.runCatching 相同，但不吞协程取消异常：
 * 捕获到 CancellationException 时原样抛出（适配 suspend 调用，避免破坏结构化取消）。
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
