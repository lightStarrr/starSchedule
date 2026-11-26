package com.star.schedule.feature.ai.data

import com.star.schedule.feature.settings.domain.AiModelCatalog
import com.star.schedule.feature.settings.domain.AiModelRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 带 60 秒内存 TTL 缓存的模型目录提供器，对齐服务端 `Cache-Control: private, max-age=60`。
 */
internal class CachedAiModelCatalogProvider(
    private val modelRepository: AiModelRepository,
    private val ttlMillis: Long = DEFAULT_TTL_MS,
    private val clockNanos: () -> Long = System::nanoTime,
) {
    private val mutex = Mutex()
    private var cachedCatalog: AiModelCatalog? = null
    private var cachedAtNanos: Long = 0L

    suspend fun getCatalog(): AiModelCatalog? {
        currentValidCache()?.let { return it }
        return mutex.withLock {
            currentValidCache()?.let { return@withLock it }
            modelRepository.fetchModels().getOrNull()?.also { fetched ->
                cachedCatalog = fetched
                cachedAtNanos = clockNanos()
            }
        }
    }

    suspend fun invalidate() {
        mutex.withLock {
            cachedCatalog = null
            cachedAtNanos = 0L
        }
    }

    private fun currentValidCache(): AiModelCatalog? {
        val cached = cachedCatalog ?: return null
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(clockNanos() - cachedAtNanos)
        return cached.takeIf { elapsedMs in 0 until ttlMillis }
    }

    private companion object {
        const val DEFAULT_TTL_MS = 60_000L
    }
}
