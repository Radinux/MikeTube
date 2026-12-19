package app.mikeneko.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Le QR code de connexion de la TV (4.2.0) : ce que la TV écrit, le téléphone le relit. */
class LocalSyncQrTest {
    @Test fun roundTrip() {
        val code = LocalSync.qrCode(LocalSync.State.Waiting("123456", "TV", "192.168.1.33:53318"))!!
        assertEquals("mikeneko-tv:192.168.1.33:53318:123456", code)
        assertEquals(Triple("192.168.1.33", 53318, "123456"), LocalSync.parseQrCode(code))
    }

    @Test fun noAddressNoCode() {
        assertNull(LocalSync.qrCode(LocalSync.State.Waiting("123456", "TV", null)))
    }

    @Test fun rejectsOtherCodes() {
        assertNull(LocalSync.parseQrCode("https://www.youtube.com/watch?v=x"))
        assertNull(LocalSync.parseQrCode("mikeneko-tv:192.168.1.33:99999:123456"))
        assertNull(LocalSync.parseQrCode("mikeneko-tv:192.168.1.33:53318:12a456"))
        assertNull(LocalSync.parseQrCode("mikeneko-tv::53318:123456"))
    }
}
