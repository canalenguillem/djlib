package es.enguillem.djlibrary.musica

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder

/** El aleatorio del reproductor, como en la web: la cancion que suena va
 *  primero y el resto detras, barajado (el de ExoPlayer baraja todo, y
 *  empezando por una del medio se saltaria las que quedaron delante).
 *
 *  Ojo con los avisos de ExoPlayer: cambiar el orden aleatorio tambien avisa
 *  de que la lista ha cambiado, y si se cambia desde dentro de otro aviso, ese
 *  aviso llega despues. Barajar al recibirlo no pararia nunca (la app se
 *  quedaba colgada), asi que solo se baraja si cambian las canciones, no el
 *  orden. */
@androidx.annotation.OptIn(UnstableApi::class)
class Aleatorio(private val player: ExoPlayer, private val alCambiar: () -> Unit) {

    // Las canciones de la cola la ultima vez que se miro
    private var firmaCola: List<String> = emptyList()
    // Orden guardado (en la web o la app) que hay que poner en cuanto entre la cola
    var ordenPendiente: List<Int>? = null
    // El orden recien puesto es el guardado: al encender el aleatorio no hay
    // que barajar otra vez. Se consume en el propio aviso.
    private var ordenRecuperado = false

    init {
        player.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (shuffleModeEnabled && !ordenRecuperado) barajarConLaActualPrimero()
                ordenRecuperado = false
                alCambiar()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                val firma = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
                if (firma == firmaCola) return
                firmaCola = firma
                val pendiente = ordenPendiente
                if (pendiente != null && pendiente.size == player.mediaItemCount) {
                    ordenPendiente = null
                    player.setShuffleOrder(DefaultShuffleOrder(pendiente.toIntArray(), System.nanoTime()))
                    if (!player.shuffleModeEnabled) {
                        ordenRecuperado = true
                        player.shuffleModeEnabled = true
                    }
                } else if (player.shuffleModeEnabled) {
                    // Lista nueva con el aleatorio puesto: empieza por la elegida
                    barajarConLaActualPrimero()
                }
            }
        })
    }

    private fun barajarConLaActualPrimero() {
        val total = player.mediaItemCount
        if (total < 2) return
        val actual = player.currentMediaItemIndex.coerceIn(0, total - 1)
        val resto = (0 until total).filter { it != actual }.shuffled()
        player.setShuffleOrder(DefaultShuffleOrder((listOf(actual) + resto).toIntArray(), System.nanoTime()))
    }

    /** El orden en que van a sonar: el de la lista, o el barajado. */
    fun ordenQueSuena(): List<Int> {
        if (!player.shuffleModeEnabled) return (0 until player.mediaItemCount).toList()
        val linea = player.currentTimeline
        val orden = mutableListOf<Int>()
        var i = linea.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && orden.size < linea.windowCount) {
            orden.add(i)
            i = linea.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return orden
    }
}
