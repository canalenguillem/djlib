package es.enguillem.djlibrary

import es.enguillem.djlibrary.api.Episodio
import es.enguillem.djlibrary.musica.AvisosPodcasts
import es.enguillem.djlibrary.musica.ServicioMusica
import es.enguillem.djlibrary.ui.fechaCorta
import es.enguillem.djlibrary.ui.reloj
import es.enguillem.djlibrary.ui.resumen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastsTest {
    private fun episodio(id: Int, status: String = "ready", posicion: Double = 0.0, escuchado: Boolean = false) =
        Episodio(id = id, title = "Episodio $id", duracion = 4455, publicado = "2026-11-28T10:00:00", status = status, posicion = posicion, listened = escuchado)

    @Test
    fun `un podcast no se confunde con una cancion`() {
        assertEquals(7, ServicioMusica.podcastId("pod:7"))
        assertNull(ServicioMusica.podcastId("t:7"))
        assertNull(ServicioMusica.podcastId("p:3:7"))
    }

    @Test
    fun `el reloj pasa de la hora`() {
        assertEquals("12:07", reloj(727_000))
        assertEquals("1:14:15", reloj(4_455_000))
    }

    @Test
    fun `la fecha se lee corta`() {
        assertEquals("28 nov 2026", fechaCorta("2026-11-28T10:00:00"))
        assertNull(fechaCorta(null))
        assertNull(fechaCorta("ayer"))
    }

    @Test
    fun `el resumen dice por donde va`() {
        assertEquals("28 nov 2026 · 1:14:15", resumen(episodio(1)))
        assertEquals("28 nov 2026 · 1:14:15 · vas por 12:07", resumen(episodio(1, posicion = 727.0)))
        assertEquals("28 nov 2026 · 1:14:15 · ✓ escuchado", resumen(episodio(1, posicion = 4440.0, escuchado = true)))
        assertEquals("28 nov 2026 · 1:14:15 · sin descargar", resumen(episodio(1, status = "none")))
        // El que suena: manda la posicion del reproductor
        assertEquals("28 nov 2026 · 1:14:15 · vas por 20:00", resumen(episodio(1, posicion = 727.0), 1_200_000))
    }

    @Test
    fun `cada episodio nuevo se avisa una sola vez`() {
        val (primera, recordar) = AvisosPodcasts.porAvisar(listOf(episodio(1), episodio(2)), emptySet())
        assertEquals(listOf(1, 2), primera.map { it.id })
        val (segunda, recordar2) = AvisosPodcasts.porAvisar(listOf(episodio(1), episodio(2), episodio(3)), recordar)
        assertEquals(listOf(3), segunda.map { it.id })
        // Lo que ya se ha visto se olvida
        val (_, recordar3) = AvisosPodcasts.porAvisar(listOf(episodio(3)), recordar2)
        assertEquals(setOf("3"), recordar3)
    }
}
