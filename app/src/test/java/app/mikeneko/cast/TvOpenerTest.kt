package app.mikeneko.cast

import app.mikeneko.cast.TvRemoteLink.Proto
import java.security.interfaces.RSAPublicKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TvOpenerTest {
    @Test
    fun `the certificate written by hand is valid and kept as it is`() {
        val made = TvIdentity.create()
        made.certificate.verify(made.certificate.publicKey)
        made.certificate.checkValidity()
        val read = TvIdentity.read(made.write())
        assertEquals(made.certificate, read.certificate)
        assertArrayEquals(made.key.encoded, read.key.encoded)
    }

    @Test
    fun `messages are read back`() {
        val sent = Proto().number(1, 200).text(5, "atvremote").message(90, Proto().text(1, "x".repeat(300))).toByteArray()
        val read = Proto.parse(sent)
        assertEquals(200L, read.number(1))
        assertEquals("atvremote", String(read.bytes(5)!!))
        assertEquals(300, Proto.parse(read.bytes(90)!!).bytes(1)!!.size)
        assertNull(read.bytes(40))
    }

    @Test
    fun `only the code shown is accepted`() {
        val phone = TvIdentity.create().certificate.publicKey as RSAPublicKey
        val tv = TvIdentity.create().certificate.publicKey as RSAPublicKey
        val good = (0..255).map { "%02XA1B2".format(it) }.filter { TvRemoteLink.secret(it, phone, tv) != null }
        assertEquals(1, good.size)
        assertNotNull(TvRemoteLink.secret(good[0].lowercase(), phone, tv))
        assertNull(TvRemoteLink.secret("12", phone, tv))
        assertNull(TvRemoteLink.secret("ZZZZZZ", phone, tv))
    }
}
