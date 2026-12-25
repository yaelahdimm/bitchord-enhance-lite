package com.music.bitchord.widget

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.music.bitchord.data.FieldLog
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.player.mimeTypeOf
import com.music.bitchord.ui.player.newCanvasDecoder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * The moving cover on the home screen.
 *
 * A widget can't play video: what it shows is handed to the launcher whole. So a few seconds of
 * the clip are taken once as small pictures, and the launcher's own `ViewFlipper` goes through
 * them. That costs this app nothing while it runs, and the launcher stops it by itself when the
 * home screen or the display goes away.
 *
 * The pictures are shared memory, so this app, the system and the launcher hold one copy.
 */
internal object MediaWidgetMotion {

    /** [key] is the cover's, [frames] in order, each drawn as [MediaWidgetArt] draws the still. */
    private class Loop(val key: String, val frames: List<Bitmap>)

    /** One loop per widget, the playing song's only. */
    private val loops = ConcurrentHashMap<Int, Loop>()
    private val failures = ConcurrentHashMap<String, Long>()
    private val lock = Mutex()

    /** Clipping to rounded corners and shared bitmaps both need API 31. */
    fun wanted(context: Context, snapshot: MediaWidgetSnapshot): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            snapshot.isPlaying && snapshot.hasTrack &&
            AppSettings.animatedCanvas.value && !AppSettings.reduceAnimation.value &&
            context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true

    private fun key(snapshot: MediaWidgetSnapshot, width: Int, height: Int) = "${snapshot.mediaId}|$width|$height"

    fun peek(id: Int, snapshot: MediaWidgetSnapshot, width: Int, height: Int): List<Bitmap>? =
        loops[id]?.takeIf { it.key == key(snapshot, width, height) }?.frames

    fun drop(id: Int) {
        loops.remove(id)
    }

    /** The loop for widget [id], or null where the song has no clip or it can't be had now. */
    suspend fun load(context: Context, id: Int, snapshot: MediaWidgetSnapshot, width: Int, height: Int, band: Int): List<Bitmap>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val key = key(snapshot, width, height)
        return lock.withLock {
            peek(id, snapshot, width, height)?.let { return@withLock it }
            loops.values.firstOrNull { it.key == key }?.let {
                loops[id] = it
                return@withLock it.frames
            }
            // The last song's: no use to anyone from here on.
            loops.remove(id)
            if (AppSettings.meteredConnection.value == true && !AppSettings.canvasOverCellular.value) return@withLock null
            val failedAt = failures[key]
            if (failedAt != null && SystemClock.elapsedRealtime() - failedAt < RETRY_AFTER_MS) return@withLock null
            val song = Song(
                videoId = snapshot.mediaId.orEmpty(),
                title = snapshot.title,
                artist = snapshot.artist,
                thumbnailUrl = snapshot.artworkUrl,
                albumName = snapshot.album,
            )
            val clip = CanvasRepository.cached(song) ?: CanvasRepository.canvasFor(song) ?: return@withLock null
            val started = SystemClock.elapsedRealtime()
            val (w, h) = WidgetClip.size(width, height)
            val captured = listOfNotNull(clip.url, clip.fallbackUrl).distinct().firstNotNullOfOrNull { capture(context, it, w, h) }
            if (captured == null) {
                failures[key] = SystemClock.elapsedRealtime()
                FieldLog.add("widget", "no pictures from the clip")
                return@withLock null
            }
            val frames = draw(captured, w, h, (band.toLong() * h / height).toInt().coerceAtLeast(1))
            loops[id] = Loop(key, frames)
            FieldLog.add(
                "widget",
                "moving: ${frames.size} pictures of ${w}x$h, ${frames.sumOf { it.allocationByteCount } / 1024} KB, " +
                    "ready in ${SystemClock.elapsedRealtime() - started} ms",
            )
            frames
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun draw(captured: List<Bitmap>, width: Int, height: Int, band: Int): List<Bitmap> =
        withContext(Dispatchers.Default) {
            try {
                List(WidgetClip.LOOP) { index ->
                    currentCoroutineContext().ensureActive()
                    val mix = WidgetClip.mix(index)
                    val drawn = MediaWidgetArt.frame(captured[mix.first], captured[mix.second], mix.amount, width, height, band)
                    drawn.asShared().also { if (it !== drawn) drawn.recycle() }
                }
            } finally {
                captured.forEach(Bitmap::recycle)
            }
        }

    /** [WidgetClip.CAPTURED] pictures off [url] at [WidgetClip.FPS], cropped to [width] x [height]; null if it won't play. */
    @OptIn(UnstableApi::class)
    private suspend fun capture(context: Context, url: String, width: Int, height: Int): List<Bitmap>? {
        val thread = HandlerThread("widget-clip").apply { start() }
        val done = CompletableDeferred<Boolean>()
        val taken = ArrayList<Bitmap>(WidgetClip.CAPTURED)
        var reader: WidgetClipReader? = null
        var complete = false
        try {
            withContext(Dispatchers.Main) {
                val player = newCanvasDecoder(context, log = false)
                try {
                    var nextAt = Long.MIN_VALUE
                    val clipSize = AtomicReference<Pair<Int, Int>?>(null)
                    fun take(from: WidgetClipReader) {
                        val at = from.next()
                        val (clipWidth, clipHeight) = clipSize.get() ?: return
                        // Off the decoder's own clock, so a late callback doesn't shift the rest.
                        if (done.isCompleted || at < nextAt) return
                        nextAt = maxOf(if (nextAt == Long.MIN_VALUE) at else nextAt, at - STEP_NS) + STEP_NS
                        val read = from.read(clipWidth, clipHeight)
                        if (taken.size % CHECK_EVERY == 0) {
                            val pixels = IntArray(width * height)
                            read.getPixels(pixels, 0, width, 0, 0, width, height)
                            check(!WidgetClip.looksMisread(pixels, width)) { "misread picture" }
                        }
                        taken += MediaWidgetArt.cropped(read, width, height)
                        read.recycle()
                        if (taken.size == WidgetClip.CAPTURED) done.complete(true)
                    }
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setMaxVideoSize(MAX_CLIP_PX, MAX_CLIP_PX)
                        .setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
                        .build()
                    player.addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                            if (videoSize.width <= 0 || videoSize.height <= 0) return
                            val across = (videoSize.width * videoSize.pixelWidthHeightRatio).roundToInt().coerceAtLeast(1)
                            clipSize.set(across to videoSize.height)
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            FieldLog.add("widget", "clip won't play: ${error.errorCodeName}")
                            done.complete(false)
                        }
                    })
                    val handler = Handler(thread.looper)
                    val made = withContext(handler.asCoroutineDispatcher()) {
                        runCatching {
                            WidgetClipReader(width, height, handler) { from ->
                                runCatching { take(from) }.onFailure {
                                    FieldLog.add("widget", "clip can't be read: $it")
                                    done.complete(false)
                                }
                            }.also { reader = it }
                        }
                    }.getOrElse {
                        FieldLog.add("widget", "clip can't be read: $it")
                        return@withContext
                    }
                    player.setVideoSurface(made.surface)
                    player.setMediaItem(MediaItem.Builder().setUri(url).apply { mimeTypeOf(url)?.let(::setMimeType) }.build())
                    player.prepare()
                    player.playWhenReady = true
                    complete = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { done.await() } == true
                    if (!complete && !done.isCompleted) FieldLog.add("widget", "clip too slow: ${taken.size} pictures")
                } finally {
                    done.complete(false)
                    player.release()
                }
            }
        } finally {
            // On the reader's own thread, behind whatever picture it is still working on.
            withContext(NonCancellable) {
                val closed = CompletableDeferred<Unit>()
                Handler(thread.looper).post {
                    reader?.close()
                    if (!complete) taken.forEach(Bitmap::recycle)
                    closed.complete(Unit)
                }
                closed.await()
                thread.quitSafely()
            }
        }
        return if (complete) taken else null
    }

    private const val STEP_NS = 1_000_000_000L / WidgetClip.FPS

    /** How many pictures apart to check that they are pictures. */
    private const val CHECK_EVERY = 10

    /** The rendition to ask for: near the size drawn, and a small download. */
    private const val MAX_CLIP_PX = 640

    private const val CAPTURE_TIMEOUT_MS = 20_000L
    private const val RETRY_AFTER_MS = 60_000L
}
