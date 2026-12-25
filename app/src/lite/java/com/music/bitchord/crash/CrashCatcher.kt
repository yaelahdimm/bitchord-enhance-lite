package com.music.bitchord.crash

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.music.bitchord.data.FieldLog
import java.io.File
import java.util.Date

/** How long after its start a crash counts as the app not opening. */
private const val STARTING_MS = 15_000L

private fun crashFile(context: Context) = File(context.filesDir, "last_crash.txt")

/** Installed as a provider so it is in place before Application.onCreate runs. */
class CrashCatcher : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = context!!.applicationContext ?: context!!
        val startedAt = SystemClock.elapsedRealtime()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                crashFile(app).writeText("${Date()} on ${thread.name}\n${error.stackTraceToString()}")
                // Settings, where the log is otherwise opened, is out of reach of an app that dies on its way up.
                if (SystemClock.elapsedRealtime() - startedAt < STARTING_MS) app.startActivity(Intent(app, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            previous?.uncaughtException(thread, error)
        }
        return true
    }

    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = 0
}

/** The saved exception, then Android's own record of how the app's processes ended (native crashes, ANRs, kills). */
class CrashActivity : android.app.Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show()
    }

    private fun show() {
        val report = report()
        val copy = Button(this).apply {
            text = "Copy log"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("BitChord log", report))
                text = "Copied"
            }
        }
        val body = TextView(this).apply {
            text = report
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            setTextIsSelectable(true)
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
                setPadding(24, 120, 24, 60)
                addView(copy)
                addView(ScrollView(context).apply { addView(body) })
            },
        )
    }

    private fun report() = buildString {
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}")
        appendLine(Build.DISPLAY)
        appendLine()
        appendLine(packageName)
        val notes = File(filesDir, FieldLog.FILE)
        if (notes.exists()) appendLine(notes.readLines().takeLast(150).joinToString("\n"))
        appendLine()
        val saved = crashFile(this@CrashActivity)
        appendLine(if (saved.exists()) saved.readText().take(12_000) else "No exception saved.")
        if (Build.VERSION.SDK_INT < 30) return@buildString
        runCatching {
            getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 6).forEach { exit ->
                appendLine("--- ${Date(exit.timestamp)} ${exit.processName} reason ${exit.reason} status ${exit.status}: ${exit.description}")
                val trace = runCatching { exit.traceInputStream?.use { it.readBytes() } }.getOrNull() ?: return@forEach
                // A native crash is a protobuf: only its readable runs are kept.
                val text = Regex("[\\x20-\\x7E\\n]{5,}").findAll(String(trace, Charsets.ISO_8859_1)).joinToString("\n") { it.value }
                appendLine(text.take(6_000))
            }
        }.onFailure { appendLine("Exit reasons unavailable: $it") }
    }
}
