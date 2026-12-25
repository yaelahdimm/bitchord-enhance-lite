package com.music.bitchord.connect

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ConnectServerTest {
    /** Another BitChord on the same phone already holds the port: move on, and don't take the app down. */
    @Test
    fun takenPortFallsBackWithoutAnUncaughtException() {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught += error }
        try {
            ServerSocket(0).use { taken ->
                val failed = CopyOnWriteArrayList<Int>()
                val server = startConnectServer(listOf(taken.localPort, 0), { port, _ -> failed += port }) {}
                assertNotNull(server)
                try {
                    val port = runBlocking { server!!.engine.resolvedConnectors().first().port }
                    assertNotEquals(taken.localPort, port)
                    Socket("127.0.0.1", port).close()
                    assertEquals(listOf(taken.localPort), failed.toList())
                    Thread.sleep(500)
                    assertEquals(emptyList<Throwable>(), uncaught.toList())
                } finally {
                    server!!.stop(0, 0)
                }
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }
}
