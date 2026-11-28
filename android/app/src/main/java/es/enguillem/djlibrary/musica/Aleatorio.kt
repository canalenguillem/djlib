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
 *  quedaba colgada), asi que solo se reacciona si cambian las canciones, no
 *  el orden.
 *
 *  Al añadir o quitar canciones con el aleatorio puesto, ExoPlayer coloca las
 *  nuevas al azar; aqui se conserva el orden que habia y la nueva va justo
 *  despues de la que suena ("a continuacion") o al final. */
@androidx.annotation.OptIn(UnstableApi::class)
class Aleatorio(private val player: ExoPlayer, private val alCambiar: () -> Unit) {

    // Las canciones de la cola la ultima vez que se miro
    private var firmaCola: List<String> = emptyList()
    // El orden aleatorio que se puso por ultima vez (posiciones en la lista)
    private var ordenPuesto: List<Int> = emptyList()
    // Orden que hay que poner en cuanto entre la cola: el guardado (en la web
    // o la app) o el de "Reproducir en aleatorio" del coche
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
                val pendiente = ordenPendiente
                // Un orden encargado manda aunque entren las mismas canciones
                // que ya habia (la misma playlist, otra vez, en aleatorio)
                if (pendiente != null && pendiente.size == player.mediaItemCount) {
                    firmaCola = firma
                    ordenPendiente = null
                    poner(pendiente)
                    if (!player.shuffleModeEnabled) {
                        ordenRecuperado = true
                        player.shuffleModeEnabled = true
                    }
                    return
                }
                if (firma == firmaCola) return
                val anterior = firmaCola
                firmaCola = firma
                if (player.shuffleModeEnabled) {
                    val ajustado = ajustar(anterior, firma)
                    if (ajustado != null) poner(ajustado) else barajarConLaActualPrimero()
                }
            }
        })
    }

    private fun poner(orden: List<Int>) {
        ordenPuesto = orden
        player.setShuffleOrder(DefaultShuffleOrder(orden.toIntArray(), System.nanoTime()))
    }

    private fun barajarConLaActualPrimero() {
        val total = player.mediaItemCount
        if (total < 2) {
            ordenPuesto = (0 until total).toList()
            return
        }
        val actual = player.currentMediaItemIndex.coerceIn(0, total - 1)
        poner(listOf(actual) + (0 until total).filter { it != actual }.shuffled())
    }

    /** El orden que habia, adaptado a canciones añadidas o quitadas de un
     *  bloque. null si el cambio es otro (una lista nueva): se baraja de cero. */
    private fun ajustar(anterior: List<String>, nueva: List<String>): List<Int>? {
        val orden = ordenPuesto
        if (orden.size != anterior.size || anterior.isEmpty()) return null
        val n = nueva.size - anterior.size
        if (n > 0) {
            val k = (0..anterior.size).firstOrNull { k ->
                nueva.subList(0, k) == anterior.subList(0, k) && nueva.subList(k + n, nueva.size) == anterior.subList(k, anterior.size)
            } ?: return null
            val desplazado = orden.map { if (it >= k) it + n else it }.toMutableList()
            val nuevas = (k until k + n).toList()
            val actual = player.currentMediaItemIndex
            // Metidas justo detras de la que suena en la lista: a continuacion
            if (k == actual + 1) {
                val donde = desplazado.indexOf(actual) + 1
                desplazado.addAll(donde, nuevas)
            } else {
                desplazado.addAll(nuevas)
            }
            return desplazado
        }
        if (n < 0) {
            val quitadas = -n
            val k = (0..nueva.size).firstOrNull { k ->
                anterior.subList(0, k) == nueva.subList(0, k) && anterior.subList(k + quitadas, anterior.size) == nueva.subList(k, nueva.size)
            } ?: return null
            return orden.filter { it !in k until k + quitadas }.map { if (it >= k + quitadas) it - quitadas else it }
        }
        return null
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
