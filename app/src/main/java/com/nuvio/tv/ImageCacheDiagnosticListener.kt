package com.nuvio.tv

import android.os.SystemClock
import android.util.Log
import coil.Coil
import coil.EventListener
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size

internal class ImageCacheDiagnosticListener : EventListener {
    private val started = SystemClock.elapsedRealtime()
    private var resolvedSize = "unknown"

    override fun resolveSizeEnd(
        request: ImageRequest,
        size: Size
    ) {
        resolvedSize = size.toString().replace(" ", "")
    }

    override fun onSuccess(
        request: ImageRequest,
        result: SuccessResult
    ) {
        val cache = Coil.imageLoader(request.context).memoryCache

        Log.i(
            "NuvioImageCache",
            "SUCCESS " +
                "source=${result.dataSource} " +
                "image=${request.data.hashCode()} " +
                "key=${result.memoryCacheKey?.hashCode()} " +
                "requested=$resolvedSize " +
                "decoded=${result.drawable.intrinsicWidth}x" +
                "${result.drawable.intrinsicHeight} " +
                "cacheBytes=${cache?.size} " +
                "maxBytes=${cache?.maxSize} " +
                "elapsedMs=${SystemClock.elapsedRealtime() - started}"
        )
    }

    override fun onCancel(request: ImageRequest) {
        Log.i(
            "NuvioImageCache",
            "CANCEL image=${request.data.hashCode()} " +
                "requested=$resolvedSize"
        )
    }
}
