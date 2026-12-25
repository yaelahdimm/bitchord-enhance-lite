package com.music.bitchord.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.LiteUpdates
import com.music.bitchord.data.LiteUpdates.Check
import kotlinx.coroutines.launch

/**
 * The lite build's updates: which version this is, a button that looks for a newer one, and what
 * came of it. One that is found opens the update sheet.
 */
@Composable
fun LiteUpdateDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val check by LiteUpdates.check.collectAsStateWithLifecycle()
    val available by AppUpdateChecker.available.collectAsStateWithLifecycle()

    fun openSheet() {
        UpdateSheet.open.value = true
        onDismiss()
    }

    fun look() {
        scope.launch {
            AppUpdateChecker.check()
            if (LiteUpdates.check.value is Check.Found) openSheet()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.app_updates)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(LiteUpdates.SIGNATURE)
                Text(stringResource(R.string.update_installed))
                val update = available
                val status = when (val now = check) {
                    Check.Looking -> stringResource(R.string.update_checking)
                    Check.Unreachable -> stringResource(R.string.update_check_offline)
                    is Check.Failed -> stringResource(R.string.update_check_error, now.code)
                    else -> when {
                        update != null ->
                            stringResource(R.string.update_available, LiteUpdates.shown(update.version))
                        now == Check.UpToDate -> stringResource(R.string.update_current)
                        else -> null
                    }
                }
                status?.let {
                    val wrong = check is Check.Unreachable || check is Check.Failed
                    Text(it, color = if (wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            if (available != null) {
                TextButton(onClick = ::openSheet) { Text(stringResource(R.string.update_now)) }
            } else {
                TextButton(onClick = ::look, enabled = check != Check.Looking) {
                    Text(stringResource(R.string.update_check_now))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}
