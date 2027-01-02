package app.mikeneko.data.room

import app.mikeneko.data.VideoItem
import java.math.BigInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomTest {
    /** Les exemples officiels de BIP-340. */
    @Test fun theOfficialSignatures() {
        val first = Schnorr.Key(BigInteger.valueOf(3))
        assertEquals("f9308a019258c31049344f85f89d5229b531c845836f99b08601f113bce036f9", first.public)
        assertEquals(
            "e907831f80848d1069a5371b402410364bdf1c5f8307b0084c55f1ce2dca821525f66a4a85ea8b71e482a74f382d2ce5ebeee8fdb2172f477df4900d310536c0",
            first.sign(ByteArray(32), ByteArray(32)).hex(),
        )
        val second = Schnorr.Key(BigInteger("b7e151628aed2a6abf7158809cf4f3c762e7160f38b4da56a784d9045190cfef", 16))
        assertEquals("dff1d77f2a671c5f36183726db2341be58feae1da2deced843240f7b502ba659", second.public)
        assertEquals(
            "6896bd60eeae296db48a229ff71dfe071bde413e6d43f917dc8dcf8c78de33418906d11ac976abccb20b091292bff4ea897efcb639ea871cfa95f6de339e4b0a",
            second.sign("243f6a8885a308d313198a2e03707344a4093822299f31d0082efa98ec4e6c89".unhex(), BigInteger.ONE.toByteArray().let { ByteArray(31) + it }).hex(),
        )
    }

    @Test fun codesAreReadHoweverTheyCome() {
        val code = RoomCode.fresh()
        assertEquals(12, code.length)
        assertEquals("K7QX-M2PA-9DTE", RoomCode.shown("K7QXM2PA9DTE"))
        for (text in listOf("K7QXM2PA9DTE", "k7qx-m2pa-9dte", " K7QX M2PA 9DTE ", "miketune://ensemble/K7QX-M2PA-9DTE",
            "Écoute avec moi sur MikeTune : K7QX-M2PA-9DTE", "Écoute avec moi : K7QX-M2PA-9DTE\nmiketune://ensemble/K7QX-M2PA-9DTE")) assertEquals(text, "K7QXM2PA9DTE", RoomCode.read(text))
        for (text in listOf("", "K7QX", "https://youtu.be/dQw4w9WgXcQ", "miketune://open", "K7QX-M2PA-9DTEE")) assertNull(text, RoomCode.read(text))
    }

    @Test fun onlyTheRoomReadsIt() {
        val seal = RoomSeal.of("K7QXM2PA9DTE")
        val sealed = seal.seal("{\"k\":\"ici\"} é", "abc")
        assertEquals("{\"k\":\"ici\"} é", seal.open(sealed, "abc"))
        assertNull(seal.open(sealed, "abd")) // un relais qui change l'expéditeur
        assertNull(RoomSeal.of("K7QXM2PA9DTF").open(sealed, "abc"))
        assertNull(seal.open("???", "abc"))
        assertEquals(32, seal.tag.length)
        assertEquals(seal.tag, RoomSeal.of("K7QXM2PA9DTE").tag)
    }

    private val song = VideoItem("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Titre", "Artiste", "https://i.ytimg.com/vi/x/hq720.jpg", durationSec = 200, albumId = "MPREb_x")
    private val state = RoomState(1, song, false, 200_000, 10_000, 5_000, true, false, 0.9f, "slowed", "normal", false, "All", true, "v1", true,
        listOf(RoomMember("a".repeat(64), "Léa"), RoomMember("b".repeat(64), "Tom")), mapOf("b".repeat(64) to 7L, "a".repeat(64) to 0L))

    @Test fun aStateComesBackTheSame() {
        assertEquals(state, RoomState.read(JSONObject(state.write().toString())))
        assertEquals(10_900L, state.positionAt(6_000))
        assertEquals(10_000L, state.copy(playing = false).positionAt(6_000))
        assertEquals(10_000L, state.copy(loading = true).positionAt(6_000))
        assertEquals(200_000L, state.positionAt(9_000_000))
    }

    @Test fun whatOthersSendIsChecked() {
        assertNull(RoomSongs.read(JSONArray().put("../../x").put("t")))
        assertNull(RoomSongs.read(JSONArray().put("dQw4w9WgXcQ").put("t").put("a").put("https://evil.example/i.ytimg.com/x.jpg"))!!.thumbnail)
        assertNull(RoomSongs.read(JSONArray().put("dQw4w9WgXcQ").put("t").put("a").put("https://evilytimg.com/x.jpg"))!!.thumbnail)
        assertNull(RoomSongs.read(JSONArray().put("dQw4w9WgXcQ").put("t").put("a").put("").put(1).put("").put("a/b?c"))!!.albumId)
        assertEquals("Léa", RoomState.name("\u202e Léa\n"))
        assertNull(RoomState.read(JSONObject()))
        val odd = RoomState.read(JSONObject("{\"e\":2,\"r\":900,\"p\":-5,\"g\":[[\"zz\",\"x\"],3]}"))!!
        assertEquals(3f, odd.speed)
        assertEquals(0L, odd.positionMs)
        assertTrue(odd.members.isEmpty())
    }

    @Test fun aBigQueueInParts() {
        val items = (0 until 500).map { song.copy(url = "https://www.youtube.com/watch?v=" + "%011d".format(it * 7919L), title = "Un titre assez long numéro $it", channel = "Artiste ${it * 31 % 97}") }
        val plain = items.reversed()
        val parts = RoomParts.split(RoomSongs.writeQueue(items, plain, 42, JSONObject().put("h", true)))
        assertTrue("${parts.size}", parts.size <= RoomParts.MOST)
        val coming = RoomParts()
        val all = parts.indices.shuffled().mapNotNull { coming.take("a", "n1", parts.size, it, parts[it]) }
        val queue = RoomSongs.readQueue(all.single())!!
        assertEquals(items.map { it.url }, queue.items.map { it.url })
        assertEquals(plain.map { it.url }, queue.plain!!.map { it.url })
        assertEquals(42, queue.index)
        assertTrue(queue.more.optBoolean("h"))
        assertNull(coming.take("a", "n2", 5_000, 0, "x"))
    }

    @Test fun theClockGapTrustsTheFastestAnswers() {
        val gap = ClockGap()
        gap.heard(1_000, 51_050, 1_100) // 50 000 pile
        gap.heard(2_000, 52_050, 2_100)
        gap.heard(3_000, 53_060, 3_100)
        gap.heard(4_000, 54_900, 5_000) // lent, tout l'aller : 50 400
        gap.heard(5_000, 55_900, 6_000)
        gap.heard(6_000, 6, 60_000) // perdu
        assertEquals(5, gap.count)
        assertTrue("${gap.ms}", gap.ms in 50_000..50_010)
    }

    /** Un lecteur qui part décalé de [start] ms et dont la place tremble. Rend l'écart final, et combien de sauts. */
    private fun follow(start: Long, seconds: Int = 30): Triple<Double, Int, Float> {
        val lock = PositionLock()
        val random = java.util.Random(4)
        var drift = start.toDouble()
        var seeks = 0
        var speed = 1f
        var fastest = 0f
        for (step in 0 until seconds * 4) {
            when (val act = lock.look((drift + random.nextGaussian() * 12).toLong(), step * 250L)) {
                PositionLock.Act.Keep -> speed = 1f
                is PositionLock.Act.Speed -> speed = act.factor
                PositionLock.Act.Seek -> { seeks++; speed = 1f; drift = 110.0 } // (un saut tombe un peu en retard)
            }
            fastest = maxOf(fastest, kotlin.math.abs(speed - 1f))
            drift -= (speed - 1f) * 250
        }
        return Triple(drift, seeks, fastest)
    }

    @Test fun theLockClosesTheGapQuietly() {
        for (start in listOf(0L, 40L, 150L, -300L, 440L, 900L, -5_000L, 60_000L)) {
            val (left, seeks, fastest) = follow(start)
            assertTrue("$start : $left", kotlin.math.abs(left) < 75)
            assertEquals("$start", if (kotlin.math.abs(start) > 450) 1 else 0, seeks)
            assertTrue(fastest <= 0.0401f)
        }
        assertEquals(0f, follow(30).third) // déjà ensemble : on ne touche à rien
    }

    @Test fun anEventIsSigned() {
        val key = Schnorr.Key()
        val event = JSONObject(RoomRelays.event(key, "00ff", "YWJj", 1_700_000_000))
        assertEquals(128, event.getString("sig").length)
        assertEquals(key.public, event.getString("pubkey"))
        assertNotNull(event.getJSONArray("tags").getJSONArray(0))
    }
}
