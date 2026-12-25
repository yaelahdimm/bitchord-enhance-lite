package com.music.bitchord.data

import android.os.Debug
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * What Automix's models leave behind. They take hundreds of megabytes while they
 * run, and closing them frees that only to the allocator, which keeps much of it in case it is
 * asked again: memory the app is counted as using, and is closed for when the phone runs short.
 */
object NativeMemory {
    /** Gives what the allocator holds unused back to the system. Takes a moment: not on the main thread. */
    fun release(after: String) {
        val before = if (FieldLog.on) summary() else null
        // The analysis library can be missing on an odd device; the memory then goes back when Android likes.
        val purged = runCatching { Purge.run() }.onFailure { Log.w("NativeMemory", "No purge", it) }.getOrDefault(false)
        if (before != null) FieldLog.add("memory", "after $after: $before, then ${summary()}" + if (purged) "" else " (no purge)")
    }

    /**
     * [release], once the threads that ran the models have ended as well (see [modelThread]).
     */
    fun releaseSoon(after: String) {
        notes.schedule({ release(after) }, SETTLE_SECONDS, TimeUnit.SECONDS)
    }

    /**
     * One thread to run models on, which ends a second after its last task. ONNX Runtime keeps the
     * buffers it packs matrices into with the thread that asked, at the largest size ever needed,
     * and closing the model leaves them there: only the thread's end frees them.
     */
    fun modelThread(name: String): ExecutorService =
        ThreadPoolExecutor(1, 1, 1L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
            Thread(task, name).apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY
            }
        }.apply { allowCoreThreadTimeOut(true) }

    /** What the image cache holds, in bytes: the covers' share of the graphics figure. */
    @Volatile var imageCacheBytes: (() -> Long)? = null

    private val notes by lazy {
        Executors.newSingleThreadScheduledExecutor { Thread(it, "memory-notes").apply { isDaemon = true } }
    }

    /** Logs what the app holds shortly after [moment], once it has settled. */
    fun noteSoon(moment: String) {
        if (!FieldLog.on) return
        notes.schedule({
            runCatching {
                val images = imageCacheBytes?.invoke()?.let { ", image cache ${it / 1_048_576} MB" }.orEmpty()
                FieldLog.add("memory", "$moment: ${summary()}$images")
            }
        }, SETTLE_SECONDS, TimeUnit.SECONDS)
    }

    private const val SETTLE_SECONDS = 3L

    private fun summary(): String {
        val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        fun mb(name: String) = (info.getMemoryStat("summary.$name")?.toIntOrNull() ?: 0) / 1024
        return "${mb("total-pss")} MB (native ${mb("native-heap")}, java ${mb("java-heap")}, graphics ${mb("graphics")}, " +
            "code ${mb("code")}, stack ${mb("stack")}, other ${mb("private-other")}, system ${mb("system")})"
    }

    private object Purge {
        init {
            System.loadLibrary("bitchord_analysis")
        }

        fun run() = nativePurge()
    }

    @JvmStatic private external fun nativePurge(): Boolean
}
