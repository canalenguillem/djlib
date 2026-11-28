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
}
