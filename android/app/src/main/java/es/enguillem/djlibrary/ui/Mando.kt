package es.enguillem.djlibrary.ui

import android.content.ComponentName
import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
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
    val origen: String? = null,
)

/** El mando a distancia del reproductor: la pantalla no reproduce nada, le
 *  dice al servicio que lo haga y pinta lo que le cuenta. */
class Mando(private val context: Context) {
    private var controlador: MediaController? = null
    private val _estado = MutableStateFlow(Sonando())
    val estado: StateFlow<Sonando> = _estado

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
        )
    }

    /** Pone a sonar la lista desde la cancion elegida. */
    fun reproducir(pistas: List<Pista>, desde: Int, origen: String) {
        val c = controlador ?: return
        val extras = ServicioMusica.extrasOrigen(origen)
        val items = pistas.map { p ->
            MediaItem.Builder()
                .setMediaId("t:${p.id}")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(p.title)
                        .setArtist(p.artista)
                        .setArtworkUri(p.portada?.toUri())
                        .setExtras(extras)
                        .build(),
                )
                .build()
        }
        c.setMediaItems(items, desde, 0)
        c.prepare()
        c.play()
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

    fun siguiente() = controlador?.seekToNextMediaItem()
    fun anterior() = controlador?.seekToPrevious()
}
