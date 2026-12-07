package es.enguillem.djlibrary

import es.enguillem.djlibrary.api.retoDe
import org.junit.Assert.assertEquals
import org.junit.Test

class EntrarConGoogleTest {
    /** El ejemplo de la RFC 7636 (PKCE): el servidor calcula el reto igual. */
    @Test
    fun elRetoEsElSha256DelSecretoEnBase64DeUrl() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            retoDe("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }
}
