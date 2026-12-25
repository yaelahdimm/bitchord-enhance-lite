package com.music.bitchord

import com.music.bitchord.data.LiteUpdates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteUpdatesTest {
    private val manifest = """{"versionCode":4802,"versionName":"1.12-e2","branch":"apk/1.12-e2",
        "size":85000000,"sha256":"${"ab".repeat(32)}","notes":"Widget","later":true}"""

    @Test
    fun `a newer build is offered with its file and checksum`() {
        val update = LiteUpdates.updateFrom(manifest, installed = 4801)!!
        assertEquals("1.12-e2", update.version)
        assertEquals(LiteUpdates.FILES + "apk/1.12-e2/app.apk", update.apkUrl)
        assertEquals("ab".repeat(32), update.apkSha256)
        assertEquals(85_000_000L, update.apkSize)
        assertEquals("Widget", update.notes)
    }

    @Test
    fun `the same or an older build is not`() {
        assertNull(LiteUpdates.updateFrom(manifest, installed = 4802))
        assertNull(LiteUpdates.updateFrom(manifest, installed = 4803))
    }

    @Test
    fun `says what came of a check`() {
        val check = { code: Int, installed: Int -> LiteUpdates.outcome(code, manifest, installed) }
        assertTrue(check(200, 4801) is LiteUpdates.Check.Found)
        assertEquals(LiteUpdates.Check.UpToDate, check(200, 4802))
        assertEquals(LiteUpdates.Check.Failed(502), check(502, 4801))
        assertEquals(LiteUpdates.Check.Failed(200), LiteUpdates.outcome(200, "<html>", 4801))
    }

    @Test
    fun `versions are shown the way the owner counts them`() {
        assertEquals("1.12.4", LiteUpdates.shown("1.12-e4"))
        assertEquals("1.12", LiteUpdates.shown("1.12"))
    }
}
