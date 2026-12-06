package app.mikeneko.data

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Base64

/**
 * Les fichiers audio de MikeTune (4.1.0), écrits sans ffmpeg : le son de YouTube tel quel (pas de
 * conversion), recopié paquet par paquet dans un fichier que tous les lecteurs connaissent, avec son
 * titre, son artiste, son album et sa pochette. L'AAC part dans un M4A ([M4aWriter]), l'Opus dans un
 * Ogg ([OggOpusWriter]). Les paquets viennent de MediaExtractor (voir [Downloads]).
 */
class AudioTags(
    val title: String,
    val artist: String,
    val album: String?,
    /** La pochette en JPEG (carrée), ou null. */
    val cover: ByteArray?,
    val coverWidth: Int = 0,
    val coverHeight: Int = 0,
    /** Les paroles (4.1.0) : en LRC si elles sont synchronisées, sinon le texte seul. */
    val lyrics: String? = null,
)

/**
 * Un M4A classique (pas fragmenté) : `ftyp`, `mdat` (les trames AAC à la suite), puis `moov` à la fin,
 * qui décrit les trames (une seule « chunk ») et porte les infos (`udta/meta/ilst` : ©nam, ©ART, ©alb,
 * covr), là où Android, les gestionnaires de musique et les ordinateurs les lisent.
 * [audioSpecificConfig] : la config AAC (le csd-0 de MediaExtractor).
 */
class M4aWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val audioSpecificConfig: ByteArray,
) {
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    private var sizes = IntArray(4096)
    private var count = 0
    private var mdatBytes = 0L
    private val mdatStart: Long

    init {
        val ftyp = box("ftyp", ascii("M4A "), int(0x200), ascii("M4A "), ascii("isom"), ascii("mp42"))
        out.write(ftyp)
        mdatStart = ftyp.size.toLong()
        out.write(int(0)) // la taille de mdat, réécrite à la fin
        out.write(ascii("mdat"))
    }

    /** Une trame AAC (1024 échantillons). */
    fun write(frame: ByteArray, length: Int = frame.size) {
        out.write(frame, 0, length)
        if (count == sizes.size) sizes = sizes.copyOf(count * 2)
        sizes[count++] = length
        mdatBytes += length
    }

    fun finish(tags: AudioTags) {
        out.flush()
        out.close()
        check(mdatBytes + 8 <= 0xFFFFFFFFL) { "fichier trop gros" }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(mdatStart)
            raf.writeInt((mdatBytes + 8).toInt())
            raf.seek(raf.length())
            raf.write(moov(tags))
        }
    }

    private fun moov(tags: AudioTags): ByteArray {
        val samples = count.toLong() * 1024
        val durationMs = samples * 1000 / sampleRate
        val matrix = concat(int(0x10000), int(0), int(0), int(0), int(0x10000), int(0), int(0), int(0), int(0x40000000))
        val mvhd = fullBox(
            "mvhd", 0, 0,
            int(0), int(0), int(1000), int(durationMs.toInt()), int(0x10000), short(0x100), ByteArray(10), matrix, ByteArray(24), int(2),
        )
        val tkhd = fullBox(
            "tkhd", 0, 7,
            int(0), int(0), int(1), int(0), int(durationMs.toInt()), ByteArray(8), short(0), short(0), short(0x100), short(0), matrix, int(0), int(0),
        )
        val mdhd = fullBox("mdhd", 0, 0, int(0), int(0), int(sampleRate), int(samples.toInt()), short(0x55C4), short(0))
        val hdlr = fullBox("hdlr", 0, 0, int(0), ascii("soun"), ByteArray(12), ascii("SoundHandler"), byteArrayOf(0))
        val esds = fullBox("esds", 0, 0, esDescriptor())
        val mp4a = box(
            "mp4a",
            ByteArray(6), short(1), // réservé, data_reference_index
            ByteArray(8), short(channels), short(16), short(0), short(0), int(sampleRate shl 16),
            esds,
        )
        val stsd = fullBox("stsd", 0, 0, int(1), mp4a)
        val stts = fullBox("stts", 0, 0, int(1), int(count), int(1024))
        val stsc = fullBox("stsc", 0, 0, int(1), int(1), int(count), int(1))
        val stsz = fullBox("stsz", 0, 0, int(0), int(count), ByteArray(count * 4).also { b ->
            for (i in 0 until count) {
                val s = sizes[i]
                b[i * 4] = (s ushr 24).toByte(); b[i * 4 + 1] = (s ushr 16).toByte(); b[i * 4 + 2] = (s ushr 8).toByte(); b[i * 4 + 3] = s.toByte()
            }
        })
        val stco = fullBox("stco", 0, 0, int(1), int((mdatStart + 8).toInt()))
        val stbl = box("stbl", stsd, stts, stsc, stsz, stco)
        val dinf = box("dinf", fullBox("dref", 0, 0, int(1), fullBox("url ", 0, 1)))
        val minf = box("minf", fullBox("smhd", 0, 0, short(0), short(0)), dinf, stbl)
        val trak = box("trak", tkhd, box("mdia", mdhd, hdlr, minf))
        return box("moov", mvhd, trak, udta(tags))
    }

    /** ES_Descriptor > DecoderConfigDescriptor (AAC, son) > DecoderSpecificInfo (la config) + SLConfig. */
    private fun esDescriptor(): ByteArray {
        val dsi = descriptor(0x05, audioSpecificConfig)
        val dcd = descriptor(0x04, concat(byteArrayOf(0x40, 0x15, 0, 0, 0), int(0), int(0), dsi))
        val sl = descriptor(0x06, byteArrayOf(0x02))
        return descriptor(0x03, concat(short(1), byteArrayOf(0), dcd, sl))
    }

    private fun descriptor(tag: Int, payload: ByteArray): ByteArray {
        val n = payload.size
        val length = byteArrayOf((0x80 or (n ushr 21 and 0x7F)).toByte(), (0x80 or (n ushr 14 and 0x7F)).toByte(), (0x80 or (n ushr 7 and 0x7F)).toByte(), (n and 0x7F).toByte())
        return concat(byteArrayOf(tag.toByte()), length, payload)
    }

    private fun udta(tags: AudioTags): ByteArray {
        fun text(type: String, value: String) = box(type, box("data", int(1), int(0), value.toByteArray(Charsets.UTF_8)))
        val items = buildList {
            add(text("©nam", tags.title))
            if (tags.artist.isNotBlank()) add(text("©ART", tags.artist))
            tags.album?.takeIf { it.isNotBlank() }?.let { add(text("©alb", it)) }
            tags.lyrics?.takeIf { it.isNotBlank() }?.let { add(text("©lyr", it)) }
            add(text("©too", "MikeTune"))
            tags.cover?.let { add(box("covr", box("data", int(13), int(0), it))) } // 13 = JPEG
        }
        val metaHdlr = fullBox("hdlr", 0, 0, int(0), ascii("mdir"), ascii("appl"), int(0), int(0), byteArrayOf(0))
        return box("udta", fullBox("meta", 0, 0, metaHdlr, box("ilst", *items.toTypedArray())))
    }

    private companion object {
        fun box(type: String, vararg parts: ByteArray): ByteArray {
            val body = concat(*parts)
            return concat(int(body.size + 8), type.toByteArray(Charsets.ISO_8859_1), body)
        }

        fun fullBox(type: String, version: Int, flags: Int, vararg parts: ByteArray) =
            box(type, int((version shl 24) or flags), *parts)
    }
}

/**
 * Un Ogg Opus (RFC 7845) : la page « OpusHead » (celle de la WebM de YouTube, recopiée), la page
 * « OpusTags » (titre, artiste, album, la pochette en METADATA_BLOCK_PICTURE), puis les paquets Opus,
 * environ 8 Ko par page. La position (granule) d'une page = les échantillons (à 48 kHz) des paquets
 * qui y finissent, comptés depuis le début : les paquets sautés (SponsorBlock) n'y sont pas.
 */
class OggOpusWriter(file: File, opusHead: ByteArray, tags: AudioTags) {
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    private val serial = (System.nanoTime() xor 0x4D696B65L).toInt()
    private var sequence = 0
    private val segments = ByteArrayOutputStream()
    private var segmentCount = 0
    private val data = ByteArrayOutputStream()
    private var pageGranule = -1L
    private var continued = false
    private var granule = 0L

    init {
        packet(opusHead, 0L)
        flush()
        packet(opusTags(tags), 0L)
        flush()
    }

    /** Un paquet Opus. */
    fun write(packet: ByteArray, length: Int = packet.size) {
        if (data.size() >= PAGE_BYTES) flush()
        granule += opusSamples(packet, length)
        packet(if (length == packet.size) packet else packet.copyOf(length), granule)
    }

    fun finish() {
        flush(last = true)
        out.flush()
        out.close()
    }

    /** Ajoute un paquet (découpé en segments de 255 octets, sur plusieurs pages s'il le faut). */
    private fun packet(p: ByteArray, granuleAfter: Long) {
        var offset = 0
        while (true) {
            if (segmentCount == 255) {
                flush()
                continued = offset > 0 // la page suivante commence au milieu de ce paquet
            }
            val n = minOf(255, p.size - offset)
            segments.write(n)
            segmentCount++
            data.write(p, offset, n)
            offset += n
            if (n < 255) {
                pageGranule = granuleAfter
                return
            }
        }
    }

    private fun flush(last: Boolean = false) {
        if (segmentCount == 0 && !last) return
        val header = ByteArrayOutputStream()
        val type = (if (continued) 0x01 else 0) or (if (sequence == 0) 0x02 else 0) or (if (last) 0x04 else 0)
        header.write(ascii("OggS"))
        header.write(0)
        header.write(type)
        header.write(le64(if (pageGranule < 0 && !last) -1L else maxOf(pageGranule, if (last) granule else 0L)))
        header.write(le32(serial))
        header.write(le32(sequence++))
        header.write(le32(0)) // CRC, calculé plus bas
        header.write(segmentCount)
        header.write(segments.toByteArray())
        val page = header.toByteArray() + data.toByteArray()
        val crc = oggCrc(page)
        page[22] = crc.toByte(); page[23] = (crc ushr 8).toByte(); page[24] = (crc ushr 16).toByte(); page[25] = (crc ushr 24).toByte()
        out.write(page)
        segments.reset()
        data.reset()
        segmentCount = 0
        pageGranule = -1L
        continued = false
    }

    private fun opusTags(tags: AudioTags): ByteArray {
        val comments = buildList {
            add("TITLE=${tags.title}")
            if (tags.artist.isNotBlank()) add("ARTIST=${tags.artist}")
            tags.album?.takeIf { it.isNotBlank() }?.let { add("ALBUM=$it") }
            tags.lyrics?.takeIf { it.isNotBlank() }?.let { add("LYRICS=$it") }
            tags.cover?.let { add("METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(flacPicture(it, tags.coverWidth, tags.coverHeight))) }
        }
        val vendor = "MikeTune".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write(ascii("OpusTags"))
        out.write(le32(vendor.size)); out.write(vendor)
        out.write(le32(comments.size))
        comments.forEach { c -> val b = c.toByteArray(Charsets.UTF_8); out.write(le32(b.size)); out.write(b) }
        return out.toByteArray()
    }

    /** Le bloc PICTURE de FLAC (type 3 = la pochette), comme le veulent les commentaires Vorbis/Opus. */
    private fun flacPicture(jpeg: ByteArray, width: Int, height: Int): ByteArray {
        val b = ByteArrayOutputStream()
        val d = DataOutputStream(b)
        val mime = "image/jpeg".toByteArray(Charsets.US_ASCII)
        d.writeInt(3); d.writeInt(mime.size); d.write(mime); d.writeInt(0)
        d.writeInt(width); d.writeInt(height); d.writeInt(24); d.writeInt(0)
        d.writeInt(jpeg.size); d.write(jpeg)
        return b.toByteArray()
    }

    companion object {
        private const val PAGE_BYTES = 8 * 1024

        /** Les échantillons (à 48 kHz) d'un paquet Opus, d'après son octet TOC (RFC 6716, 3.1). */
        fun opusSamples(packet: ByteArray, length: Int = packet.size): Int {
            if (length < 1) return 0
            val toc = packet[0].toInt() and 0xFF
            val config = toc ushr 3
            val frame = when {
                config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3] // SILK : 10, 20, 40, 60 ms
                config < 16 -> intArrayOf(480, 960)[config and 1] // hybride : 10, 20 ms
                else -> intArrayOf(120, 240, 480, 960)[config and 3] // CELT : 2,5, 5, 10, 20 ms
            }
            val frames = when (toc and 3) {
                0 -> 1
                1, 2 -> 2
                else -> if (length >= 2) packet[1].toInt() and 0x3F else 0
            }
            return frame * frames
        }

        private val CRC_TABLE = IntArray(256) { i ->
            var r = i shl 24
            repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
            r
        }

        /** Le CRC d'une page Ogg (polynôme 0x04C11DB7, sans réflexion, départ à 0). */
        fun oggCrc(page: ByteArray): Int {
            var crc = 0
            for (b in page) crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
            return crc
        }

        /** Un OpusHead quand la WebM n'en donne pas (rare) : version 1, 312 échantillons de pré-saut. */
        fun opusHead(channels: Int, inputRate: Int): ByteArray =
            concat(ascii("OpusHead"), byteArrayOf(1, channels.toByte()), le16(312), le32(inputRate), le16(0), byteArrayOf(0))
    }
}

/**
 * Les paroles écrites dans un fichier audio (4.1.0) : `LYRICS` / `UNSYNCEDLYRICS` d'un Ogg Opus, `©lyr`
 * d'un M4A ; null s'il n'y en a pas (ou un autre format).
 */
object EmbeddedLyrics {
    fun read(file: File): String? = runCatching {
        when (file.extension.lowercase()) {
            "opus", "ogg", "oga" -> fromOgg(file)
            "m4a", "mp4", "aac" -> fromMp4(file)
            else -> null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Le 2e paquet d'un Ogg (les commentaires), recollé à travers les pages ; au plus 16 Mo lus. */
    private fun fromOgg(file: File): String? {
        val packets = mutableListOf<ByteArray>()
        var current = ByteArrayOutputStream()
        java.io.DataInputStream(java.io.BufferedInputStream(file.inputStream())).use { input ->
            var read = 0L
            while (packets.size < 2 && read < 16L * 1024 * 1024) {
                val header = ByteArray(27)
                input.readFully(header)
                if (String(header, 0, 4, Charsets.US_ASCII) != "OggS") return null
                val count = header[26].toInt() and 0xFF
                val lacing = ByteArray(count).also { input.readFully(it) }
                read += 27 + count
                for (l in lacing) {
                    val n = l.toInt() and 0xFF
                    val chunk = ByteArray(n).also { input.readFully(it) }
                    read += n
                    current.write(chunk)
                    if (n < 255) {
                        packets += current.toByteArray()
                        current = ByteArrayOutputStream()
                    }
                }
            }
        }
        val tags = packets.getOrNull(1) ?: return null
        var i = 8 // « OpusTags »
        fun le(at: Int) = (tags[at].toInt() and 0xFF) or ((tags[at + 1].toInt() and 0xFF) shl 8) or ((tags[at + 2].toInt() and 0xFF) shl 16) or ((tags[at + 3].toInt() and 0xFF) shl 24)
        i += 4 + le(i)
        val count = le(i)
        i += 4
        repeat(count) {
            val n = le(i)
            val comment = String(tags, i + 4, n, Charsets.UTF_8)
            i += 4 + n
            val key = comment.substringBefore('=').uppercase()
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS") return comment.substringAfter('=')
        }
        return null
    }

    /** moov › udta › meta › ilst › ©lyr › data, en sautant d'une boîte à l'autre. */
    private fun fromMp4(file: File): String? = RandomAccessFile(file, "r").use { raf ->
        fun find(start: Long, end: Long, type: String): Pair<Long, Long>? {
            var at = start
            while (at + 8 <= end) {
                raf.seek(at)
                var size = raf.readInt().toLong() and 0xFFFFFFFFL
                val name = ByteArray(4).also { raf.readFully(it) }
                var header = 8L
                if (size == 1L) { size = raf.readLong(); header = 16 }
                if (size == 0L) size = end - at
                if (size < header) return null
                if (String(name, Charsets.ISO_8859_1) == type) return (at + header) to (at + size)
                at += size
            }
            return null
        }
        val moov = find(0, raf.length(), "moov") ?: return null
        val udta = find(moov.first, moov.second, "udta") ?: return null
        val meta = find(udta.first, udta.second, "meta") ?: return null
        val ilst = find(meta.first + 4, meta.second, "ilst") ?: return null
        val lyr = find(ilst.first, ilst.second, "©lyr") ?: return null
        val data = find(lyr.first, lyr.second, "data") ?: return null
        val length = (data.second - data.first - 8).toInt()
        if (length <= 0) return null
        raf.seek(data.first + 8)
        String(ByteArray(length).also { raf.readFully(it) }, Charsets.UTF_8)
    }
}

private fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var i = 0
    for (p in parts) { p.copyInto(out, i); i += p.size }
    return out
}

private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
private fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
private fun short(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())
private fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
private fun le64(v: Long) = ByteArray(8) { i -> (v ushr (8 * i)).toByte() }
