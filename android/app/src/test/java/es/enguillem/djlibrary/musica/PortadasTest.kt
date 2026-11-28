package es.enguillem.djlibrary.musica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PortadasTest {
    @Test
    fun soloCaratulasDeYoutube() {
        assertEquals(
            "content://es.enguillem.djlibrary.portadas/yt/dQw4w9WgXcQ",
            Portadas.uri("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg").toString(),
        )
        assertNull(Portadas.uri(null))
        assertNull(Portadas.uri("https://evil.example/vi/dQw4w9WgXcQ/x.jpg"))
        assertNull(Portadas.uri("https://i.ytimg.com/vi/../../etc/passwd"))
    }
}
