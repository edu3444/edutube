package com.mochyy.mochymusic.torrent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentUtilsTest {

    @Test
    fun validatesMagnetLinks() {
        val valid = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Big+Buck+Bunny"
        assertTrue(TorrentUtils.isValidMagnet(valid))
        assertEquals("Big Buck Bunny", TorrentUtils.extractMagnetName(valid))
        assertEquals("0123456789abcdef0123456789abcdef01234567", TorrentUtils.extractMagnetInfoHash(valid))

        assertFalse(TorrentUtils.isValidMagnet("https://example.com/file.torrent"))
        assertFalse(TorrentUtils.isValidMagnet("magnet:?dn=NoHash"))
        assertNull(TorrentUtils.extractMagnetInfoHash("magnet:?dn=NoHash"))
    }

    @Test
    fun classifiesAudioAndVideoExtensions() {
        assertEquals(TorrentMediaKind.AUDIO, TorrentUtils.classifyMedia("01 - Track.flac"))
        assertEquals(TorrentMediaKind.AUDIO, TorrentUtils.classifyMedia("song.MP3"))
        assertEquals(TorrentMediaKind.VIDEO, TorrentUtils.classifyMedia("Concert.1080p.mkv"))
        assertEquals(TorrentMediaKind.VIDEO, TorrentUtils.classifyMedia("clip.mp4"))
        assertEquals(TorrentMediaKind.OTHER, TorrentUtils.classifyMedia("readme.txt"))
        assertEquals(TorrentMediaKind.OTHER, TorrentUtils.classifyMedia("noextension"))
    }

    @Test
    fun formatsBytesAndSpeeds() {
        assertEquals("0 B", TorrentUtils.formatBytes(0L))
        assertEquals("512 B", TorrentUtils.formatBytes(512L))
        assertEquals("1.5 MB", TorrentUtils.formatBytes(1536L * 1024L))
        assertEquals("0 KB/s", TorrentUtils.formatSpeed(0L))
        assertEquals("2.0 MB/s", TorrentUtils.formatSpeed(2L * 1024L * 1024L))
    }
}
