package com.ye.zhijiantheater

import coil.intercept.Interceptor
import coil.request.ImageResult
import com.ye.zhijiantheater.data.network.ImageGatewayRequest

internal class GatewayImageCacheInterceptor(
    private val gatewayIdProvider: () -> String,
    private val isPinnedOrigin: (String, String) -> Boolean,
) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String ?: return chain.proceed(request)
        val gw = gatewayIdProvider()
        val shared = isPinnedOrigin(url, gw)
        val key = GatewayImageCacheLogic.requestKey(url, gw, shared) ?: return chain.proceed(request)
        val tagged = request.newBuilder().memoryCacheKey(key).diskCacheKey(key)
            .tag(ImageGatewayRequest::class.java, ImageGatewayRequest(gw, shared)).build()
        return chain.proceed(tagged)
    }
}
