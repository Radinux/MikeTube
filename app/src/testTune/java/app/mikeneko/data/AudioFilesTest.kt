package app.mikeneko.data

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.1.0 : les fichiers M4A / Ogg Opus que MikeTune écrit lui-même (vérifiés aussi avec ffprobe/ffmpeg). */
class AudioFilesTest {
    private val tags = AudioTags("Titre", "Artiste", "Album", ByteArray(200_000) { it.toByte() }, 1, 1)

    @Test fun opusPacketDurations() {
        assertEquals(960, OggOpusWriter.opusSamples(byteArrayOf((31 shl 3).toByte()))) // CELT 20 ms, 1 trame
        assertEquals(1920, OggOpusWriter.opusSamples(byteArrayOf(((31 shl 3) or 1).toByte()))) // 2 trames
        assertEquals(2880, OggOpusWriter.opusSamples(byteArrayOf(((3 shl 3) or 0).toByte()))) // SILK 60 ms
        assertEquals(480 * 3, OggOpusWriter.opusSamples(byteArrayOf(((14 shl 3) or 3).toByte(), 3))) // hybride 10 ms × 3
    }

    @Test fun oggPagesAreValid() {
        val file = File.createTempFile("test", ".opus")
        try {
            val w = OggOpusWriter(file, OggOpusWriter.opusHead(2, 48000), tags)
            repeat(500) { w.write(ByteArray(300) { i -> if (i == 0) (31 shl 3).toByte() else 7 }) }
            w.finish()
            val bytes = file.readBytes()
            var i = 0
            var pages = 0
            var lastGranule = 0L
            var flags = 0
            while (i < bytes.size) {
                assertEquals("OggS", String(bytes, i, 4, Charsets.US_ASCII))
                val n = bytes[i + 26].toInt() and 0xFF
                val size = 27 + n + (0 until n).sumOf { bytes[i + 27 + it].toInt() and 0xFF }
                val page = bytes.copyOfRange(i, i + size)
                val stored = page.copyOfRange(22, 26)
                for (k in 22..25) page[k] = 0
                val crc = OggOpusWriter.oggCrc(page)
                assertArrayEquals(byteArrayOf(crc.toByte(), (crc ushr 8).toByte(), (crc ushr 16).toByte(), (crc ushr 24).toByte()), stored)
                val granule = (0 until 8).fold(0L) { g, k -> g or ((bytes[i + 6 + k].toLong() and 0xFF) shl (8 * k)) }
                if (granule != -1L) { assertTrue(granule >= lastGranule); lastGranule = granule }
                flags = bytes[i + 5].toInt()
                if (pages == 0) assertEquals(2, flags)
                pages++
                i += size
            }
            assertEquals(4, flags and 4) // la dernière page ferme le flux
            assertEquals(500L * 960, lastGranule)
        } finally {
            file.delete()
        }
    }

    @Test fun m4aBoxesCoverTheFile() {
        val file = File.createTempFile("test", ".m4a")
        try {
            val w = M4aWriter(file, 44100, 2, byteArrayOf(0x12, 0x10))
            repeat(300) { w.write(ByteArray(370) { 1 }) }
            w.finish(tags)
            val bytes = file.readBytes()
            var i = 0
            val types = mutableListOf<String>()
            while (i < bytes.size) {
                val size = ((bytes[i].toInt() and 0xFF) shl 24) or ((bytes[i + 1].toInt() and 0xFF) shl 16) or ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
                types += String(bytes, i + 4, 4, Charsets.US_ASCII)
                i += size
            }
            assertEquals(listOf("ftyp", "mdat", "moov"), types)
            assertEquals(bytes.size, i)
        } finally {
            file.delete()
        }
    }
    @Test fun lyricsAreWrittenAndReadBack() {
        val lrc = "[00:01.50]Première ligne\n[01:02.03]Deuxième"
        val withLyrics = AudioTags("T", "A", null, null, lyrics = lrc)
        val opus = File.createTempFile("test", ".opus")
        val m4a = File.createTempFile("test", ".m4a")
        try {
            OggOpusWriter(opus, OggOpusWriter.opusHead(2, 48000), withLyrics).apply { write(byteArrayOf((31 shl 3).toByte(), 1)); finish() }
            M4aWriter(m4a, 44100, 2, byteArrayOf(0x12, 0x10)).apply { write(ByteArray(10)); finish(withLyrics) }
            assertEquals(lrc, EmbeddedLyrics.read(opus))
            assertEquals(lrc, EmbeddedLyrics.read(m4a))
            val parsed = lyricsFromText(lrc)!!
            assertEquals(listOf(1500L, 62030L), parsed.synced.map { it.timeMs })
            assertEquals(lrc, parsed.toLrc())
        } finally {
            opus.delete(); m4a.delete()
        }
    }
}
