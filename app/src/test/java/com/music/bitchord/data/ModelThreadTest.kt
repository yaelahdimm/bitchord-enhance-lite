package com.music.bitchord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.Callable

class ModelThreadTest {
    @Test
    fun `runs in order on one thread, which ends when idle and comes back when asked`() {
        val executor = NativeMemory.modelThread("model-test")
        val ran = mutableListOf<Int>()
        val threads = (1..20).map { n ->
            executor.submit(Callable { ran += n; Thread.currentThread() })
        }.map { it.get() }
        assertEquals((1..20).toList(), ran)
        threads.forEach { assertSame(threads.first(), it) }

        threads.first().join(5_000)
        assertFalse(threads.first().isAlive)
        assertNotSame(threads.first(), executor.submit(Callable { Thread.currentThread() }).get())
        executor.shutdown()
    }
}
