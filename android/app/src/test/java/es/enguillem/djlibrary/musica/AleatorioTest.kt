package es.enguillem.djlibrary.musica

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** El aleatorio con un ExoPlayer de verdad. La version 0.2.0 se quedaba en un
 *  bucle sin fin al barajar (la app "no responde"): con el timeout, si vuelve
 *  a pasar, el test falla en vez de colgarse. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AleatorioTest {
    private lateinit var player: ExoPlayer
    private lateinit var aleatorio: Aleatorio
    private var avisos = 0

    @Before
    fun preparar() {
        player = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
            .setMediaSourceFactory(FakeMediaSourceFactory())
            .build()
        aleatorio = Aleatorio(player) { avisos++ }
    }

    @After
    fun soltar() = player.release()

    private fun canciones(n: Int) = (1..n).map { MediaItem.Builder().setMediaId("t:$it").setUri("https://x/$it").build() }

    private fun esperar() = shadowOf(Looper.getMainLooper()).idle()

    @Test(timeout = 20_000)
    fun encenderloNoSeCuelgaYEmpiezaPorLaQueSuena() {
        player.setMediaItems(canciones(8), 3, 0)
        player.prepare()
        esperar()
        player.shuffleModeEnabled = true
        esperar()
        val orden = aleatorio.ordenQueSuena()
        assertEquals(3, orden.first())
        assertEquals((0 until 8).toSet(), orden.toSet())
        assertEquals(1, avisos)
    }

    @Test(timeout = 20_000)
    fun listaNuevaConAleatorioEmpiezaPorLaElegida() {
        player.shuffleModeEnabled = true
        esperar()
        player.setMediaItems(canciones(6), 4, 0)
        player.prepare()
        esperar()
        val orden = aleatorio.ordenQueSuena()
        assertEquals(4, orden.first())
        assertEquals(6, orden.size)
    }

    @Test(timeout = 20_000)
    fun recuperaElOrdenGuardadoSinBarajarlo() {
        val guardado = listOf(2, 0, 4, 1, 3)
        aleatorio.ordenPendiente = guardado
        player.setMediaItems(canciones(5), 2, 0)
        player.prepare()
        esperar()
        assertEquals(true, player.shuffleModeEnabled)
        assertEquals(guardado, aleatorio.ordenQueSuena())
    }

    @Test(timeout = 20_000)
    fun laMismaListaOtraVezEnAleatorioTomaElOrdenEncargado() {
        player.shuffleModeEnabled = true
        player.setMediaItems(canciones(5), 0, 0)
        player.prepare()
        esperar()
        val encargado = listOf(3, 1, 4, 0, 2)
        aleatorio.ordenPendiente = encargado
        player.setMediaItems(canciones(5), 3, 0)
        esperar()
        assertEquals(encargado, aleatorio.ordenQueSuena())
        assertEquals(3, player.currentMediaItemIndex)
    }

    @Test(timeout = 20_000)
    fun apagarYEncenderVariasVeces() {
        player.setMediaItems(canciones(10), 0, 0)
        player.prepare()
        repeat(5) {
            player.shuffleModeEnabled = true
            esperar()
            player.shuffleModeEnabled = false
            esperar()
        }
        assertEquals((0 until 10).toList(), aleatorio.ordenQueSuena())
    }

    @Test(timeout = 20_000)
    fun aContinuacionConAleatorioVaDetrasDeLaQueSuena() {
        player.setMediaItems(canciones(6), 2, 0)
        player.prepare()
        player.shuffleModeEnabled = true
        esperar()
        val antes = aleatorio.ordenQueSuena()
        // Como hace el boton "a continuacion": detras de la actual en la lista
        player.addMediaItem(3, MediaItem.Builder().setMediaId("t:99").setUri("https://x/99").build())
        esperar()
        val despues = aleatorio.ordenQueSuena()
        assertEquals(7, despues.size)
        assertEquals(2, despues[0])
        assertEquals(3, despues[1])
        // El resto, en el mismo orden que tenian (con los indices corridos)
        assertEquals(antes.drop(1).map { if (it >= 3) it + 1 else it }, despues.drop(2))
    }

    @Test(timeout = 20_000)
    fun alFinalConAleatorioVaUltima() {
        player.setMediaItems(canciones(5), 0, 0)
        player.prepare()
        player.shuffleModeEnabled = true
        esperar()
        val antes = aleatorio.ordenQueSuena()
        player.addMediaItem(MediaItem.Builder().setMediaId("t:99").setUri("https://x/99").build())
        esperar()
        assertEquals(antes + 5, aleatorio.ordenQueSuena())
    }

    @Test(timeout = 20_000)
    fun quitarConAleatorioConservaElOrden() {
        player.setMediaItems(canciones(6), 0, 0)
        player.prepare()
        player.shuffleModeEnabled = true
        esperar()
        val antes = aleatorio.ordenQueSuena()
        player.removeMediaItem(4)
        esperar()
        assertEquals(antes.filter { it != 4 }.map { if (it > 4) it - 1 else it }, aleatorio.ordenQueSuena())
    }
}
