package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What the lite build notes for the log in its Settings, on a phone no cable reaches: how long
 * Automix took and what memory went where. Does nothing in any other build.
 */
object FieldLog {
    const val FILE = "field_log.txt"
    private const val KEEP_LINES = 200

    /** The screen that shows it, which only the lite build has. */
    const val SCREEN = "com.music.bitchord.crash.CrashActivity"

    val on = BuildConfig.FLAVOR == "lite"
    private val writer by lazy { Executors.newSingleThreadExecutor { Thread(it, "field-log").apply { isDaemon = true } } }
    @Volatile private var file: File? = null
    private var last = ""

    fun install(context: Context) {
        if (!on) return
        file = File(context.filesDir, FILE)
        writer.execute {
            runCatching {
                file?.takeIf { it.exists() }?.let { it.writeText(it.readLines().takeLast(KEEP_LINES).joinToString("\n", postfix = "\n")) }
            }
        }
        add("app", "started, ${BuildConfig.VERSION_NAME} ${BuildConfig.FLAVOR}")
    }

    /** Repeats of the line before are left out. */
    fun add(about: String, text: String) {
        val into = file ?: return
        val now = Date()
        writer.execute {
            val line = "$about: $text"
            if (line == last) return@execute
            last = line
            runCatching { into.appendText("${SimpleDateFormat("HH:mm:ss", Locale.US).format(now)} $line\n") }
        }
    }
}
