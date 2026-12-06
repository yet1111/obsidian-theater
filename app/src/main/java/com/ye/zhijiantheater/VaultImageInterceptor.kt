package com.ye.zhijiantheater

import coil.intercept.Interceptor
import coil.request.ImageResult
import java.io.File
import coil.request.ErrorResult
import com.ye.zhijiantheater.data.workspace.Workspace

internal class VaultImageInterceptor(private val owner: () -> String = { "" }, private val resolve: suspend (String) -> File?) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val mapped = mapRequest(request.data, request) { file, cacheKey ->
            request.newBuilder().data(file).memoryCacheKey(cacheKey).diskCacheKey(cacheKey).build()
        }
        if (mapped === request && request.data is String && Workspace.isLocalOwnerKey(owner())) {
            return ErrorResult(null, request, java.io.FileNotFoundException("本机金库没有这张图片"))
        }
        return chain.proceed(mapped)
    }

    internal suspend fun <T> mapRequest(data: Any, original: T, rewrite: (File, String) -> T): T {
        val expected = owner()
        val file = (data as? String)?.let { resolve(it) } ?: return original
        if (owner() != expected) return original
        return rewrite(file, "vault_blob:" + file.name)
    }
}
