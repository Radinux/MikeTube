package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NearbySyncTest {
    /** Le même message que dans `linux/core/src/nearby.rs` : les deux applis se comprennent. */
    @Test fun theSameMessageAsLinux() {
        val key = NearbyMessage.key("123456789012345678901||")
        val text = NearbyMessage.write(key, 1_800_000_000, "00112233aabbccdd", "music")
        assertEquals("1 1800000000 00112233aabbccdd music ab54a6274baff7e234aa49b9988d9213", text)
        assertEquals(text, NearbyMessage.text(NearbyMessage.packet(text)))
        assertEquals("00112233aabbccdd" to "music", NearbyMessage.read(key, text, 1_800_000_060))
    }

    @Test fun othersAndOldMessagesAreIgnored() {
        val key = NearbyMessage.key("me||")
        val text = NearbyMessage.write(key, 1000, "aa", "music")
        assertNull(NearbyMessage.read(NearbyMessage.key("someone||"), text, 1000))
        assertNull(NearbyMessage.read(key, text, 1121))
        assertNull(NearbyMessage.read(key, text.replace("music", "video"), 1000))
        assertNull(NearbyMessage.text(byteArrayOf(0, 0, 0x84.toByte())))
    }
}
