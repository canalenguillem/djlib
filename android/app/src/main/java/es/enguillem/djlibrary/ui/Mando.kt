package es.enguillem.djlibrary.ui

import android.content.ComponentName
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import es.enguillem.djlibrary.api.Episodio
import es.enguillem.djlibrary.api.Pista
import es.enguillem.djlibrary.musica.ServicioMusica
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.guava.await

data class Sonando(
    val titulo: String? = null,
    val artista: String? = null,
    val portada: String? = null,
    val reproduciendo: Boolean = false,
    val haySiguiente: Boolean = false,
    val aleatorio: Boolean = false,
    /** Si lo que suena es un episodio de podcast, su id. */
    val podcast: Int? = null,
    val velocidad: Float = 1f,
)

/** Una cancion de la cola, en el orden en que va a sonar. `indice` es su
 *  posicion en la lista del reproductor (para saltar a ella o quitarla). */
data class EnCola(
    val indice: Int,
    val titulo: String,
    val artista: String?,
    val portada: String?,
    val actual: Boolean,
)

/** El mando a distancia del reproductor: la pantalla no reproduce nada, le
 *  dice al servicio que lo haga y pinta lo que le cuenta. */
class Mando(private val context: Context) {
    private var controlador: MediaController? = null
    private val _estado = MutableStateFlow(Sonando())
    val estado: StateFlow<Sonando> = _estado
    private val _cola = MutableStateFlow<List<EnCola>>(emptyList())
    val cola: StateFlow<List<EnCola>> = _cola

    suspend fun conectar() {
        if (controlador != null) return
        val token = SessionToken(context, ComponentName(context, ServicioMusica::class.java))
        val c = MediaController.Builder(context, token).buildAsync().await()
        c.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = refrescar()
        })
        controlador = c
        refrescar()
    }

    fun soltar() {
        controlador?.release()
        controlador = null
    }

    private fun refrescar() {
        val c = controlador ?: return
        val m = c.mediaMetadata
        _estado.value = Sonando(
            titulo = m.title?.toString(),
            artista = m.artist?.toString(),
            portada = m.artworkUri?.toString(),
            reproduciendo = c.isPlaying,
            haySiguiente = c.hasNextMediaItem(),
            aleatorio = c.shuffleModeEnabled,
            podcast = c.currentMediaItem?.mediaId?.let { ServicioMusica.podcastId(it) },
            velocidad = c.playbackParameters.speed,
        )
        _cola.value = ordenQueSuena(c).map { i ->
            val d = c.getMediaItemAt(i).mediaMetadata
            EnCola(i, d.title?.toString() ?: "", d.artist?.toString(), d.artworkUri?.toString(), i == c.currentMediaItemIndex)
        }
    }

    private fun ordenQueSuena(c: MediaController): List<Int> {
        val linea = c.currentTimeline
        if (linea.isEmpty) return emptyList()
        val orden = mutableListOf<Int>()
        var i = linea.getFirstWindowIndex(c.shuffleModeEnabled)
        while (i != C.INDEX_UNSET && orden.size < linea.windowCount) {
            orden.add(i)
            i = linea.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
        }
        return orden
    }

    /** Por donde va y cuanto dura, en milisegundos (se pregunta a menudo). */
    fun posicion(): Pair<Long, Long> {
        val c = controlador ?: return 0L to 0L
        val dura = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        return c.currentPosition.coerceAtLeast(0) to dura
    }

    fun irAlSegundo(ms: Long) = controlador?.seekTo(ms)

    private fun item(p: Pista, origen: String?): MediaItem {
        val datos = MediaMetadata.Builder()
            .setTitle(p.title)
            .setArtist(p.artista)
            .setArtworkUri(p.portada?.toUri())
        if (origen != null) datos.setExtras(ServicioMusica.extrasOrigen(origen))
        return MediaItem.Builder().setMediaId("t:${p.id}").setMediaMetadata(datos.build()).build()
    }

    /** Pone a sonar la lista desde la cancion elegida. Con `aleatorio`,
     *  empieza por una cualquiera y sigue barajada. */
    fun reproducir(pistas: List<Pista>, desde: Int, origen: String, aleatorio: Boolean = false) {
        val c = controlador ?: return
        if (pistas.isEmpty()) return
        if (aleatorio) c.shuffleModeEnabled = true
        val inicio = if (aleatorio) pistas.indices.random() else desde
        c.setMediaItems(pistas.map { item(it, origen) }, inicio, 0)
        c.prepare()
        c.play()
    }

    /** Pone un episodio de podcast. El servicio lo coloca donde se dejo. */
    fun reproducirPodcast(e: Episodio) {
        val c = controlador ?: return
        val datos = MediaMetadata.Builder().setTitle(e.title).setArtist(e.canal).setArtworkUri(e.portada?.toUri()).build()
        c.setMediaItems(
            listOf(MediaItem.Builder().setMediaId("pod:${e.id}").setMediaMetadata(datos).build()),
            0,
            (e.posicion * 1000).toLong(),
        )
        c.prepare()
        c.play()
    }

    /** Adelante o atras unos milisegundos, sin salirse del audio. */
    fun saltar(ms: Long) {
        val c = controlador ?: return
        val tope = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        c.seekTo((c.currentPosition + ms).coerceIn(0, tope))
    }

    fun ponerVelocidad(velocidad: Float) = controlador?.setPlaybackSpeed(velocidad)

    /** Añade una cancion a la cola: justo despues de la que suena o al final.
     *  Con la cola vacia, la pone a sonar. */
    fun encolar(pista: Pista, siguiente: Boolean) {
        val c = controlador ?: return
        if (c.mediaItemCount == 0) {
            c.setMediaItems(listOf(item(pista, "Cola")), 0, 0)
            c.prepare()
            c.play()
            return
        }
        val donde = if (siguiente) c.currentMediaItemIndex + 1 else c.mediaItemCount
        c.addMediaItem(donde.coerceIn(0, c.mediaItemCount), item(pista, null))
    }

    fun irA(indice: Int) {
        val c = controlador ?: return
        c.seekTo(indice, 0)
        c.play()
    }

    fun quitar(indice: Int) {
        val c = controlador ?: return
        if (indice != c.currentMediaItemIndex) c.removeMediaItem(indice)
    }

    fun alternar() {
        val c = controlador ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun alternarAleatorio() {
        controlador?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    fun siguiente() = controlador?.seekToNextMediaItem()
    fun anterior() = controlador?.seekToPrevious()
}
