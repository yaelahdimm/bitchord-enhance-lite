package com.music.bitchord.connect

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.connect.PcSpeaker.Companion.continues
import com.music.bitchord.connect.PcSpeaker.Companion.keepsPlaying
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Anti-Hero on the computer, Hannah Montana paused on the phone. */
class PcSpeakerTest {
    private val antiHero = track("antihero001")
    private val nextThere = track("nextonpc001")
    private val laterThere = track("lateronpc01")
    private val hannah = track("hannahmon01")
    private val hannahNext = track("hannahmon02")
    private val picked = track("pickedhere1")

    private val sent = mutableListOf<ConnectMessage>()
    private val later = mutableListOf<() -> Unit>()
    private val phone = Phone()
    private val speaker = PcSpeaker({ phone.player }, { _, message -> sent += message; true }, {}, {}, { _, run -> later += run }).also { phone.speaker = it }

    private fun playing(track: ConnectTrack) = State(active = true, playing = true, track = track, positionMs = 60_000, durationMs = 200_000)

    private fun connect() {
        phone.set(listOf(hannah, hannahNext), 0)
        speaker.start("pc", playing(antiHero), 0L, Queue(listOf(antiHero, nextThere, laterThere), 0))
    }

    @Test
    fun `a computer that is playing keeps its song and the phone shows it`() {
        connect()
        assertEquals(emptyList<ConnectMessage>(), sent)
        assertEquals("antihero001", phone.current)
        assertEquals(listOf("antihero001", "nextonpc001", "lateronpc01"), phone.ids)
        assertTrue(speaker.active && speaker.isPlaying && speaker.playWhenReady)
        assertEquals(200_000L, speaker.durationMs)
    }

    @Test
    fun `the phone is its remote from then on`() {
        connect()
        speaker.pause()
        phone.seekTo(1)
        assertEquals(listOf(Control("pause"), Control("jump", id = "nextonpc001", index = 1)), sent)
    }

    @Test
    fun `it moves on by itself without the phone sending anything`() {
        connect()
        speaker.onState(playing(nextThere))
        speaker.onQueue(Queue(listOf(antiHero, nextThere, laterThere, hannah), 1))
        assertEquals(emptyList<ConnectMessage>(), sent)
        assertEquals("nextonpc001", phone.current)
        assertEquals(listOf("antihero001", "nextonpc001", "lateronpc01", "hannahmon01"), phone.ids)
    }

    @Test
    fun `a queue edited on the phone takes over at the next song`() {
        connect()
        phone.insert(1, picked)
        assertFalse(sent.any { it is Load })
        // Its own queue, sent again, does not undo the edit.
        speaker.onQueue(Queue(listOf(antiHero, nextThere, laterThere), 0))
        assertEquals(listOf("antihero001", "pickedhere1", "nextonpc001", "lateronpc01"), phone.ids)

        speaker.onState(playing(nextThere))
        val load = sent.filterIsInstance<Load>().single()
        assertEquals("pickedhere1", load.tracks[load.index].id)
        assertTrue(load.playing)
        assertEquals("pickedhere1", phone.current)
    }

    @Test
    fun `leaving asks a computer playing its own music to pause`() {
        connect()
        speaker.stop(resumeHere = false)
        assertEquals(listOf(Control("pause"), Release(stop = true)), sent)
    }

    @Test
    fun `disconnecting leaves the computer playing and the phone paused`() {
        connect()
        speaker.letGo()
        assertEquals(emptyList<ConnectMessage>(), sent)
        assertFalse(speaker.active)
        assertFalse(phone.playWhenReady)
        // What the computer does next is no longer this phone's.
        speaker.onState(playing(nextThere))
        assertEquals("antihero001", phone.current)

        handOver()
        speaker.letGo()
        assertEquals(emptyList<ConnectMessage>(), sent)
        assertFalse(phone.playWhenReady)
    }

    @Test
    fun `a disconnected computer is told nothing of what plays here`() {
        val told = playing(hannah).copy(volume = 0.4f).hidden()
        assertEquals(State(active = false, playing = false, volume = 0.4f), told)
    }

    @Test
    fun `only a computer showing the phone's song mirrors it`() {
        assertTrue(mirrorsPhone(playing(hannah).copy(active = false, playing = false)))
        assertFalse(mirrorsPhone(playing(hannah)))
        assertFalse(mirrorsPhone(State(active = false, playing = false)))
        assertFalse(mirrorsPhone(null))
    }

    @Test
    fun `a phone that is playing still sends its music over`() {
        phone.set(listOf(hannah, hannahNext), 0)
        phone.playWhenReady = true
        speaker.start("pc", playing(antiHero), 0L, Queue(listOf(antiHero), 0))
        val load = sent.single() as Load
        assertEquals("hannahmon01", load.tracks[load.index].id)
        assertTrue(load.playing)
    }

    @Test
    fun `a computer that is not playing is sent the phone's song`() {
        phone.set(listOf(hannah), 0)
        speaker.start("pc", playing(antiHero).copy(playing = false), 0L, null)
        assertTrue(sent.single() is Load)
        assertFalse(keepsPlaying(playing(track("file:///a.mp3")), phonePlaying = false))
    }

    @Test
    fun `only a queue played on or added to is a continuation`() {
        val before = Queue(listOf(antiHero, nextThere, laterThere), 0)
        assertTrue(continues(before, Queue(listOf(nextThere, laterThere, picked), 0)))
        assertFalse(continues(before, Queue(listOf(antiHero, laterThere, nextThere), 0)))
    }

    /** The phone's music is playing on the computer. */
    private fun handOver() {
        phone.set(listOf(hannah, hannahNext), 0)
        phone.playWhenReady = true
        speaker.start("pc")
        speaker.onState(playing(hannah))
        sent.clear()
    }

    private fun assertLoads(track: ConnectTrack) {
        val load = sent.filterIsInstance<Load>().single()
        assertEquals(track.id, load.tracks[load.index].id)
        assertTrue(load.playing)
        assertEquals(emptyList<ConnectMessage>(), sent.filter { it is Queue || it is Control })
    }

    @Test
    fun `a song tapped in a list plays on the computer`() {
        handOver()
        phone.pick(listOf(picked, laterThere), 0)
        speaker.play()
        assertLoads(picked)
    }

    @Test
    fun `also one tapped while the computer plays its own music`() {
        connect()
        phone.pick(listOf(picked, hannah), 0)
        speaker.play()
        assertLoads(picked)
    }

    @Test
    fun `also one the computer already has further on`() {
        connect()
        phone.pick(listOf(laterThere, hannah), 0)
        assertLoads(laterThere)
    }

    @Test
    fun `next on the phone holds until the computer follows`() {
        for (start in listOf(::connect to nextThere, ::handOver to hannahNext)) {
            sent.clear()
            later.clear()
            speaker.stop(resumeHere = false)
            sent.clear()
            start.first()
            phone.seekTo(1)
            speaker.play()
            assertEquals(listOf<ConnectMessage>(Control("jump", id = start.second.id, index = 1)), sent)
            // A report from before the jump arrived: the phone does not go back.
            speaker.onState(playing(track("somethingel")))
            assertEquals(start.second.id, phone.current)
            speaker.onState(playing(start.second))
            later.forEach { it() }
            assertFalse(sent.any { it is Load })
        }
    }

    @Test
    fun `a computer that ignores the jump is sent the queue`() {
        handOver()
        phone.seekTo(1)
        speaker.onState(playing(hannah))
        sent.clear()
        later.single()()
        assertLoads(hannahNext)
    }

    private fun track(id: String) = ConnectTrack(id = id, title = id)

    /** A player's queue and nothing else, telling the speaker what the service does. */
    private inner class Phone {
        lateinit var speaker: PcSpeaker
        var playWhenReady = false
        private var items = mutableListOf<MediaItem>()
        private var at = 0
        val ids get() = items.map { it.mediaId }
        val current get() = items[at].mediaId

        fun set(tracks: List<ConnectTrack>, index: Int) {
            items = tracks.map { MediaItem.Builder().setMediaId(it.id).build() }.toMutableList()
            at = index
        }

        /** What tapping a song in a list does: a new queue, the song in it current. */
        fun pick(tracks: List<ConnectTrack>, index: Int) {
            set(tracks, index)
            speaker.onLocalQueueChanged()
            speaker.onLocalTransition(items[at], Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        }

        fun insert(index: Int, track: ConnectTrack) {
            items.add(index, MediaItem.Builder().setMediaId(track.id).build())
            speaker.onLocalQueueChanged()
        }

        fun seekTo(index: Int) {
            if (index == at) return
            at = index
            speaker.onLocalTransition(items[at], Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        }

        @Suppress("UNCHECKED_CAST")
        val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            when (method.name) {
                "getCurrentMediaItem" -> items.getOrNull(at)
                "getCurrentMediaItemIndex" -> at
                "getMediaItemCount" -> items.size
                "getMediaItemAt" -> items[args[0] as Int]
                "hasNextMediaItem" -> at + 1 < items.size
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackState" -> Player.STATE_READY
                "getCurrentPosition" -> 5_000L
                "getRepeatMode" -> Player.REPEAT_MODE_OFF
                "pause" -> { playWhenReady = false; null }
                "seekToNextMediaItem" -> { seekTo(at + 1); null }
                "seekTo" -> { if (args.size == 2) seekTo(args[0] as Int); null }
                "setMediaItems" -> {
                    items = (args[0] as List<MediaItem>).toMutableList()
                    at = args[1] as Int
                    speaker.onLocalQueueChanged()
                    speaker.onLocalTransition(items[at], Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
                    null
                }
                "replaceMediaItems" -> {
                    items = (items.take(args[0] as Int) + (args[2] as List<MediaItem>) + items.drop(args[1] as Int)).toMutableList()
                    speaker.onLocalQueueChanged()
                    null
                }
                "stop", "prepare", "play", "setRepeatMode" -> null
                else -> error("not expected: ${method.name}")
            }
        } as ExoPlayer
    }
}
