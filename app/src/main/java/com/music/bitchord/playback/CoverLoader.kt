package com.music.bitchord.playback

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.music.bitchord.data.FieldLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Loads the session's covers from the web through the app's own image cache, and anything else
 * with [other].
 *
 * Media3's loader keeps nothing on disk and fetches one cover at a time: one connection that hung
 * held up every song's cover after it for as long as it took to give up, and a cover that failed
 * was not asked for again.
 */
@OptIn(UnstableApi::class)
internal class CoverLoader(private val context: Context, private val other: BitmapLoader) : BitmapLoader by other {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (uri.scheme != "https" && uri.scheme != "http") return other.loadBitmap(uri)
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            val bitmap = runCatching { load(uri.toString()) }.getOrNull()
            if (bitmap != null) future.set(bitmap) else future.setException(IOException("no cover after ${WAITS_MS.size} tries"))
        }
        return future
    }

    private suspend fun load(address: String): Bitmap? {
        for ((turn, wait) in WAITS_MS.withIndex()) {
            delay(wait)
            val result = withTimeoutOrNull(TRY_MS) {
                SingletonImageLoader.get(context).execute(
                    ImageRequest.Builder(context).data(address).size(coil3.size.Size.ORIGINAL).allowHardware(false).build(),
                )
            }
            if (result is SuccessResult) return result.image.toBitmap()
            FieldLog.add("cover", "try ${turn + 1}: ${(result as? ErrorResult)?.throwable ?: "too slow"}")
        }
        return null
    }

    companion object {
        private const val TRY_MS = 6_000L
        private val WAITS_MS = longArrayOf(0, 500, 2_000, 5_000, 15_000)

        /** Has the cover at [address] on the phone by the time its song plays. */
        fun prepare(context: Context, address: String?) {
            if (address?.startsWith("http") != true) return
            SingletonImageLoader.get(context).enqueue(
                ImageRequest.Builder(context).data(address).size(coil3.size.Size.ORIGINAL).allowHardware(false).build(),
            )
        }
    }
}
