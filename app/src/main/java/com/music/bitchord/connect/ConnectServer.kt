package com.music.bitchord.connect

import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope

/**
 * Starts the server on the first of [ports] that is free (0 is any free port), or returns null.
 *
 * CIO binds in a coroutine of its own. A taken port fails [EmbeddedServer.start], and is also
 * thrown there with nobody to catch it, which on Android ends the app: hence the handler.
 */
internal fun startConnectServer(
    ports: List<Int>,
    onFailure: (port: Int, error: Throwable) -> Unit,
    module: Application.() -> Unit,
): EmbeddedServer<*, *>? = ports.firstNotNullOfOrNull { port ->
    runCatching {
        CoroutineScope(CoroutineExceptionHandler { _, _ -> }).embeddedServer(CIO, port = port, host = "0.0.0.0", module = module)
            .also { it.start(wait = false) }
    }.onFailure { onFailure(port, it) }.getOrNull()
}
