package com.music.bitchord.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.File
import kotlin.concurrent.thread

/**
 * Updates the app through Android's own way for an app to update itself, which
 * may skip the "install this update?" screen. Android decides: it can still ask,
 * and Play Protect still looks at the package. Whatever it refuses goes to the
 * ordinary installer instead.
 */
@RequiresApi(31)
internal object SelfInstall {
    private const val ACTION = "com.music.bitchord.SELF_INSTALL"

    fun start(context: Context, apk: File, otherwise: () -> Unit) {
        thread(name = "self-install") {
            val installer = context.packageManager.packageInstaller
            var id = -1
            runCatching {
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    setSize(apk.length())
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("app", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out, 1 shl 16) }
                        session.fsync(out)
                    }
                    listen(context, otherwise)
                    val answer = PendingIntent.getBroadcast(
                        context,
                        id,
                        Intent(ACTION).setPackage(context.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    FieldLog.add("update", "installing")
                    session.commit(answer.intentSender)
                }
            }.onFailure {
                FieldLog.add("update", "own install failed: $it")
                if (id != -1) runCatching { installer.abandonSession(id) }
                ContextCompat.getMainExecutor(context).execute(otherwise)
            }
        }
    }

    /** Only hears of questions and failures: on success Android has already closed the app. */
    private fun listen(context: Context, otherwise: () -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        FieldLog.add("update", "Android asks first")
                        val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        runCatching { context.startActivity(question!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { otherwise() }
                    }
                    PackageInstaller.STATUS_SUCCESS -> context.unregisterReceiver(this)
                    else -> {
                        context.unregisterReceiver(this)
                        FieldLog.add("update", "install refused: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                        // The person's own no is an answer, not a failure to work around.
                        if (status != PackageInstaller.STATUS_FAILURE_ABORTED) otherwise()
                    }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
