package com.music.bitchord.data

import com.music.bitchord.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.IOException

/**
 * Where the lite build gets its updates: its own public repo, read without any key.
 * `latest.json` on the `updates` branch names the newest build, whose APK is `app.apk` on a
 * branch of its own (so an old build can be dropped without rewriting anything else).
 */
object LiteUpdates {
    const val REPO = "yaelahdimm/bitchord-enhance-lite"
    const val FILES = "https://raw.githubusercontent.com/$REPO/"

    val on: Boolean get() = BuildConfig.FLAVOR == "lite"

    /** [version] as Settings shows it: build 4 of 1.12 is 1.12.4. */
    fun shown(version: String): String = version.replace("-e", ".")

    /** The build's name, maker and version, as Settings shows them. */
    val SIGNATURE: String = "Bitchord Enhance by Yaelah.dim ${shown(BuildConfig.VERSION_NAME)}"

    @Serializable
    internal data class Latest(
        val versionCode: Int,
        val versionName: String,
        val branch: String,
        val size: Long,
        val sha256: String,
        val notes: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** The update [manifest] offers a build numbered [installed], or null when it is no newer. */
    internal fun updateFrom(manifest: String, installed: Int): AppUpdateChecker.UpdateInfo? {
        val latest = json.decodeFromString<Latest>(manifest)
        if (latest.versionCode <= installed) return null
        return AppUpdateChecker.UpdateInfo(
            version = latest.versionName,
            releaseUrl = "https://github.com/$REPO",
            apkUrl = "$FILES${latest.branch}/app.apk",
            apkSha256 = latest.sha256,
            apkSize = latest.size,
            notes = latest.notes,
        )
    }

    /** How the last look for a newer build went, for Settings to say. */
    sealed interface Check {
        data object NotYet : Check
        data object Looking : Check
        data object UpToDate : Check
        data class Found(val update: AppUpdateChecker.UpdateInfo) : Check
        data object Unreachable : Check
        data class Failed(val code: Int) : Check
    }

    private val _check = MutableStateFlow<Check>(Check.NotYet)
    val check = _check.asStateFlow()

    /** What GitHub's answer [code] with [manifest] means to a build numbered [installed]. */
    internal fun outcome(code: Int, manifest: String, installed: Int): Check =
        if (code == 200) {
            runCatching { updateFrom(manifest, installed) }
                .fold({ if (it == null) Check.UpToDate else Check.Found(it) }, { Check.Failed(code) })
        } else {
            Check.Failed(code)
        }

    /** Asks the repo for a newer build. Blocking. */
    internal fun fetch(): AppUpdateChecker.UpdateInfo? {
        _check.value = Check.Looking
        val result = try {
            Http.client.newCall(Request.Builder().url("${FILES}updates/latest.json").build()).execute()
                .use { outcome(it.code, it.body.string(), BuildConfig.VERSION_CODE) }
        } catch (_: IOException) {
            Check.Unreachable
        }
        FieldLog.add(
            "update",
            when (result) {
                is Check.Found -> "found ${result.update.version}"
                Check.UpToDate -> "up to date (${BuildConfig.VERSION_NAME})"
                else -> "check failed: $result"
            },
        )
        _check.value = result
        return (result as? Check.Found)?.update
    }
}
