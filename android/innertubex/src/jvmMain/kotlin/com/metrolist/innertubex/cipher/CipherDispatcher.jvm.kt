package com.metrolist.innertubex.cipher

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val CIPHER_STACK_BYTES = 16_777_216L

/** The interpreter recurses deeply: one thread with a large stack, let go when it has nothing to do. */
internal actual val cipherDispatcher: CoroutineDispatcher =
    ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS, LinkedBlockingQueue()) { block ->
        Thread(null, block, "cipher", CIPHER_STACK_BYTES).apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }.asCoroutineDispatcher()
