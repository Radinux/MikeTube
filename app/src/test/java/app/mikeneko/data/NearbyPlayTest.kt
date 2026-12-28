package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyPlayTest {
    private val key = PlayPacket.key("123456789012345678901||")

    /** Le même paquet que dans `linux/core/src/remote.rs` : les deux applis se comprennent. */
    @Test fun theSamePacketAsLinux() {
        val packet = PlayPacket.write(key, "{\"k\":\"qui\"}", ByteArray(12) { it.toByte() })
        assertEquals("002827000102030405060708090a0be7e60b0b246386fc4063d8cce8064b0d22792134c6f14fb8e79d06", packet.takeLast(42).joinToString("") { "%02x".format(it) })
        assertEquals("000102030405060708090a0b" to "{\"k\":\"qui\"}", PlayPacket.read(key, packet))
    }

    @Test fun longPacketsAndOthers() {
        val text = "é".repeat(500)
        val packet = PlayPacket.write(key, text)
        assertEquals(text, PlayPacket.read(key, packet)?.second)
        assertNull(PlayPacket.read(PlayPacket.key("someone||"), packet))
        assertNull(PlayPacket.read(key, packet.copyOf(packet.size - 3)))
        assertNull(NearbyMessage.text(packet)) // (une version d'avant l'ignore)
    }

    @Test fun aQueueInParts() {
        val text = (1..3000).joinToString(",") { (it * 7919L % 100_003).toString() }
        val parts = PlayPacket.split(text)
        assertTrue(parts.size > 3 && parts.all { it.length <= 960 })
        assertEquals(text, PlayPacket.join(parts))
        assertNull(PlayPacket.join(parts.dropLast(1)))
    }
}
