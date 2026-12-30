@file:OptIn(ExperimentalCoilApi::class)

package cc.ysocial.android.images

import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.network.CacheStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.Options

internal fun isCacheableImageStatus(code: Int) = code in 200..299 || code == 304

internal class SuccessOnlyCacheStrategy : CacheStrategy by CacheStrategy.DEFAULT {
    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult =
        if (isCacheableImageStatus(networkResponse.code)) {
            CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
        } else {
            CacheStrategy.WriteResult.DISABLED
        }
}

internal suspend fun <T> retryAfterEviction(load: suspend () -> T, failed: (T) -> Boolean, evict: () -> Boolean): T {
    val result = load()
    return if (failed(result) && evict()) load() else result
}

internal class EvictBadCacheInterceptor(private val diskCache: () -> DiskCache?) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult = retryAfterEviction(
        load = { chain.proceed() },
        failed = { it is ErrorResult },
        evict = {
            val key = chain.request.diskCacheKey ?: chain.request.data as? String
            key != null && diskCache()?.remove(key) == true
        },
    )
}
