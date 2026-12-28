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

    private fun device(id: String, since: Long, playing: Boolean = true, cold: Boolean = false, title: String = "Song") =
        NearbyPlay.Device(id, id, "tv", title = title, playing = playing, since = since, cold = cold)

    /** Un seul appareil a le son, et tous désignent le même. */
    @Test fun whoHasTheSound() {
        val tv = device("tv", 100)
        // Personne ici : on copie celui qui joue
        assertEquals("tv", soundHolder(listOf(tv), null)?.id)
        assertNull(soundHolder(listOf(device("tv", 0)), null))
        assertNull(soundHolder(listOf(device("tv", 100, title = "")), null))
        // « Ça joue ici » : le dernier qui l'a dit
        assertNull(soundHolder(listOf(tv), device("me", 200)))
        assertEquals("tv", soundHolder(listOf(device("tv", 300)), device("me", 200))?.id)
        // Celui qui joue passe devant une pause plus récente (le téléphone rentre à la maison avec sa musique)
        assertNull(soundHolder(listOf(device("tv", 300, playing = false)), device("me", 200)))
        // L'appareil disparu puis revenu reprend sa place à ceux qui avaient gardé son morceau
        assertEquals("tv", soundHolder(listOf(device("tv", 100, playing = false)), device("zz", 100, playing = false, cold = true))?.id)
    }

    /** Vu de chaque appareil, il n'y a jamais deux sons, ni aucun. */
    @Test fun everyDeviceAgrees() {
        val all = listOf(device("a", 100), device("b", 100), device("c", 90), device("d", 120, playing = false), device("e", 100, cold = true))
        val holders = all.filter { me -> soundHolder(all - me, me) == null }
        assertEquals(1, holders.size)
        all.filter { it != holders.single() }.forEach { me -> assertEquals(holders.single(), soundHolder(all - me, me)) }
        assertEquals(holders.single(), soundHolder(all, null))
    }

    /** L'ordre d'avant l'aléatoire voyage avec la file. */
    @Test fun theOrderBeforeShuffle() {
        fun song(id: String) = VideoItem("https://www.youtube.com/watch?v=$id", id, "", null)
        val plain = listOf("a", "b", "c").map(::song)
        assertEquals("[1,2,0]", plainOrder(listOf(plain[2], plain[0], plain[1]), plain).toString())
        assertEquals("[]", plainOrder(plain, null).toString())
        // (la file envoyée peut n'être qu'une partie)
        assertEquals("[0]", plainOrder(listOf(plain[1]), plain).toString())
    }
}
