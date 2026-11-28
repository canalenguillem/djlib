package es.enguillem.djlibrary.musica

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.R
import es.enguillem.djlibrary.api.EstadoParaGuardar
import es.enguillem.djlibrary.api.Pista
import es.enguillem.djlibrary.api.Playlist
import es.enguillem.djlibrary.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** El reproductor de la app. Suena aqui y no en la pantalla, asi que sigue con
 *  la app cerrada, y es lo que ven Android Auto, la pantalla de bloqueo, la
 *  notificacion y los botones del volante o de los auriculares.
 *
 *  Para Android Auto ofrece un catalogo: "Sonando" (la cola) y "Playlists"
 *  (las del usuario y las que le comparten), y dentro de cada playlist sus
 *  canciones. Al elegir una, suena la playlist entera desde ella.
 *
 *  La cola es la misma que la de la web: se recupera del servidor al empezar
 *  y se guarda mientras suena, asi se sigue donde se dejo en cualquier sitio.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ServicioMusica : MediaLibraryService() {

    private lateinit var player: ExoPlayer
    private lateinit var sesionMedia: MediaLibrarySession
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app get() = application as DjLibraryApp
    private val api get() = app.api

    // De donde sale lo que suena ("Que cabron", "Cola"...), para guardarlo
    private var origen: String? = null
    private val playlists = mutableMapOf<Int, Playlist>()

    // Orden aleatorio guardado que hay que poner en cuanto entre la cola
    private var ordenPendiente: List<Int>? = null
    // Mientras se cambia el orden aleatorio, para no reaccionar a ese cambio
    private var ajustando = false
    private val comandoAleatorio = SessionCommand(ACCION_ALEATORIO, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            // El audio se pide con el token, por el mismo cliente que la API
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(api.cliente)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // Se calla si entra una llamada o el navegador del coche habla
                true,
            )
            // Al quitar los auriculares o desconectar el Bluetooth, pausa
            .setHandleAudioBecomingNoisy(true)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = guardar()
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) guardar()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (shuffleModeEnabled) barajarConLaActualPrimero()
                sesionMedia.setCustomLayout(ImmutableList.of(botonAleatorio()))
                guardar()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (ajustando || reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                val pendiente = ordenPendiente
                if (pendiente != null && pendiente.size == player.mediaItemCount) {
                    // La cola guardada estaba barajada: se pone tal cual
                    ordenPendiente = null
                    ajustando = true
                    player.setShuffleOrder(DefaultShuffleOrder(pendiente.toIntArray(), System.nanoTime()))
                    player.shuffleModeEnabled = true
                    ajustando = false
                } else if (player.shuffleModeEnabled) {
                    // Lista nueva con el aleatorio puesto: empieza por la elegida
                    barajarConLaActualPrimero()
                }
            }
        })

        val abrirApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        sesionMedia = MediaLibrarySession.Builder(this, player, Catalogo())
            .setSessionActivity(abrirApp)
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().also { it.setSmallIcon(R.drawable.ic_musica) },
        )

        // Por donde va, cada 15 segundos mientras suena
        scope.launch {
            while (isActive) {
                delay(15_000)
                if (player.isPlaying) guardar()
            }
        }
        scope.launch { restaurar() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = sesionMedia

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Si no suena nada al cerrar la app, el servicio tampoco tiene que seguir
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        guardar()
        scope.cancel()
        sesionMedia.release()
        player.release()
        super.onDestroy()
    }

    // --- Aleatorio -----------------------------------------------------------

    /** El aleatorio de ExoPlayer baraja todo, y empezando por una del medio
     *  se saltaria las que quedaron delante. Como en la web: la que suena va
     *  primero y el resto detras, barajado. */
    private fun barajarConLaActualPrimero() {
        val total = player.mediaItemCount
        if (total < 2) return
        val actual = player.currentMediaItemIndex.coerceIn(0, total - 1)
        val resto = (0 until total).filter { it != actual }.shuffled()
        ajustando = true
        player.setShuffleOrder(DefaultShuffleOrder((listOf(actual) + resto).toIntArray(), System.nanoTime()))
        ajustando = false
    }

    private fun botonAleatorio(): CommandButton = CommandButton.Builder()
        .setDisplayName(if (player.shuffleModeEnabled) "Quitar aleatorio" else "Aleatorio")
        .setIconResId(if (player.shuffleModeEnabled) R.drawable.ic_aleatorio_activo else R.drawable.ic_aleatorio)
        .setSessionCommand(comandoAleatorio)
        .build()

    /** El orden en que van a sonar: el de la lista, o el barajado. */
    private fun ordenQueSuena(): List<Int> {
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

    // --- Cola compartida con la web -----------------------------------------

    private fun guardar() {
        if (!app.sesion.conectada.value || player.mediaItemCount == 0) return
        val ids = (0 until player.mediaItemCount).mapNotNull { trackId(player.getMediaItemAt(it).mediaId) }
        if (ids.size != player.mediaItemCount) return
        val orden = ordenQueSuena()
        if (orden.size != ids.size) return
        val estado = EstadoParaGuardar(
            trackIds = ids,
            orden = orden,
            puesto = orden.indexOf(player.currentMediaItemIndex).takeIf { it >= 0 },
            posicion = player.currentPosition.coerceAtLeast(0) / 1000.0,
            origen = origen,
            aleatorio = player.shuffleModeEnabled,
        )
        // Fuera del scope del servicio: al cerrarse tambien tiene que llegar
        CoroutineScope(Dispatchers.IO).launch { runCatching { api.guardarEstado(estado) } }
    }

    /** La cola guardada (en la web o aqui), lista para darle a play. */
    private suspend fun colaGuardada(): MediaSession.MediaItemsWithStartPosition? {
        if (!app.sesion.conectada.value) return null
        val estado = runCatching { api.estado() }.getOrNull() ?: return null
        val lista = estado.tracks
        if (lista.isEmpty() || estado.orden.size != lista.size) return null
        origen = estado.origen
        // La lista en su orden original; si estaba barajada, el orden
        // aleatorio se pone en cuanto entre (onTimelineChanged)
        ordenPendiente = if (estado.aleatorio) estado.orden else null
        val sonaba = estado.puesto?.let { estado.orden.getOrNull(it) } ?: estado.orden.first()
        return MediaSession.MediaItemsWithStartPosition(
            lista.map { item(it, "t:${it.id}") },
            sonaba.coerceIn(0, lista.size - 1),
            (estado.posicion * 1000).toLong(),
        )
    }

    private suspend fun restaurar() {
        if (player.mediaItemCount > 0) return
        val guardada = colaGuardada() ?: return
        if (player.mediaItemCount > 0) return
        player.setMediaItems(guardada.mediaItems, guardada.startIndex, guardada.startPositionMs)
        player.prepare()
    }

    // --- Catalogo para Android Auto ---------------------------------------------

    private fun item(pista: Pista, mediaId: String): MediaItem = MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(api.urlAudio(pista.id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(pista.title)
                .setArtist(pista.artista)
                .setArtworkUri(pista.portada?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build(),
        )
        .build()

    private fun carpeta(id: String, titulo: String, subtitulo: String? = null): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(titulo)
                .setSubtitle(subtitulo)
                .setIsPlayable(false)
                .setIsBrowsable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                .build(),
        )
        .build()

    private fun aviso(texto: String): MediaItem = MediaItem.Builder()
        .setMediaId("aviso")
        .setMediaMetadata(MediaMetadata.Builder().setTitle(texto).setIsPlayable(false).setIsBrowsable(false).build())
        .build()

    private suspend fun playlist(id: Int): Playlist = playlists[id] ?: api.playlist(id).also { playlists[id] = it }

    private val busquedas = mutableMapOf<String, List<MediaItem>>()

    private fun normal(texto: String) =
        java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().trim()

    /** Lo que se busca con la lupa: primero las playlists cuyo nombre lo
     *  contiene, despues las canciones. */
    private suspend fun buscarCatalogo(texto: String): List<MediaItem> {
        val q = normal(texto)
        val listas = api.playlists().filter { normal(it.name).contains(q) }.map { carpeta("crate:${it.id}", it.name) }
        val pistas = api.buscar(texto).map { item(it, "t:${it.id}") }
        return listas + pistas
    }

    /** Lo que se pide por voz: una playlist si su nombre coincide; si no, las
     *  canciones de la biblioteca que coinciden. Sin texto ("pon musica"), la
     *  cola guardada. */
    private suspend fun porVoz(texto: String): Pair<String?, List<Pista>> {
        val q = normal(texto)
        if (q.isEmpty()) {
            val guardado = runCatching { api.estado() }.getOrNull()
            return guardado?.origen to (guardado?.let { e -> e.orden.mapNotNull { e.tracks.getOrNull(it) } } ?: emptyList())
        }
        val resumenes = api.playlists()
        val lista = resumenes.firstOrNull { normal(it.name) == q } ?: resumenes.firstOrNull { normal(it.name).contains(q) }
        if (lista != null) {
            val p = playlist(lista.id)
            return p.name to p.tracks.filter { it.status == "ready" }
        }
        return "Búsqueda: $texto" to api.buscar(texto)
    }

    private suspend fun hijos(padre: String): List<MediaItem> {
        if (!app.sesion.conectada.value) return listOf(aviso("Abre DJ Library en el móvil e inicia sesión"))
        return when {
            padre == RAIZ -> listOf(carpeta(COLA, "Sonando"), carpeta(PLAYLISTS, "Playlists"))
            padre == COLA -> (0 until player.mediaItemCount).map { i ->
                val actual = player.getMediaItemAt(i)
                actual.buildUpon().setMediaId("c:$i:${trackId(actual.mediaId)}").build()
            }.ifEmpty { listOf(aviso("No suena nada. Elige una playlist.")) }
            padre == PLAYLISTS -> {
                // Se vuelven a pedir: puede haber nuevas o con mas canciones
                playlists.clear()
                api.playlists().map { p ->
                    val cuantas = "${p.canciones} ${if (p.canciones == 1) "canción" else "canciones"}"
                    carpeta("crate:${p.id}", p.name, if (p.esMia) cuantas else "$cuantas · de ${p.dueno}")
                }.ifEmpty { listOf(aviso("Todavía no tienes playlists")) }
            }
            padre.startsWith("crate:") -> {
                val id = padre.removePrefix("crate:").toInt()
                playlist(id).tracks.filter { it.status == "ready" }.map { item(it, "p:$id:${it.id}") }
            }
            else -> emptyList()
        }
    }

    private inner class Catalogo : MediaLibrarySession.Callback {
        /** A todos (la app, el coche, la notificacion) se les ofrece tambien
         *  el boton de aleatorio. */
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val base = super.onConnect(session, controller)
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(base.availableSessionCommands.buildUpon().add(comandoAleatorio).build())
                .setAvailablePlayerCommands(base.availablePlayerCommands)
                .setCustomLayout(ImmutableList.of(botonAleatorio()))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACCION_ALEATORIO) {
                player.shuffleModeEnabled = !player.shuffleModeEnabled
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(carpeta(RAIZ, "DJ Library"), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            try {
                val todos = hijos(parentId)
                val desde = (page * pageSize).coerceAtMost(todos.size)
                val hasta = (desde + pageSize).coerceAtMost(todos.size)
                LibraryResult.ofItemList(ImmutableList.copyOf(todos.subList(desde, hasta)), params)
            } catch (e: Exception) {
                LibraryResult.ofError(SessionError.ERROR_IO)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            when (mediaId) {
                RAIZ -> LibraryResult.ofItem(carpeta(RAIZ, "DJ Library"), null)
                COLA -> LibraryResult.ofItem(carpeta(COLA, "Sonando"), null)
                PLAYLISTS -> LibraryResult.ofItem(carpeta(PLAYLISTS, "Playlists"), null)
                else -> LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        /** Lo que llega de fuera (la pantalla, Android Auto) viene sin la
         *  direccion del audio: se le pone aqui. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.mapNotNull { m -> trackId(m.mediaId)?.let { m.buildUpon().setUri(api.urlAudio(it)).build() } }
                .toMutableList(),
        )

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val unico = mediaItems.singleOrNull()?.mediaId
            val inicio = if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs
            val pedido = mediaItems.singleOrNull()?.requestMetadata?.searchQuery
            when {
                // Por voz: "pon Que cabron" o "pon Bad Gyal"
                pedido != null -> {
                    val (titulo, pistas) = porVoz(pedido)
                    origen = titulo
                    MediaSession.MediaItemsWithStartPosition(pistas.map { item(it, "t:${it.id}") }, 0, 0)
                }
                // Una cancion de una playlist en Android Auto: suena la playlist
                // entera desde ella
                unico != null && unico.startsWith("p:") -> {
                    val (crateId, trackId) = unico.removePrefix("p:").split(":").map { it.toInt() }
                    val lista = playlist(crateId)
                    origen = lista.name
                    val items = lista.tracks.filter { it.status == "ready" }.map { item(it, "p:$crateId:${it.id}") }
                    val desde = items.indexOfFirst { trackId(it.mediaId) == trackId }.coerceAtLeast(0)
                    MediaSession.MediaItemsWithStartPosition(items, desde, inicio)
                }
                // Una de "Sonando": se salta a ella sin tocar la cola
                unico != null && unico.startsWith("c:") -> {
                    val puesto = unico.split(":")[1].toInt()
                    val cola = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                    MediaSession.MediaItemsWithStartPosition(cola, puesto.coerceIn(0, cola.size - 1), inicio)
                }
                else -> {
                    origen = mediaItems.firstOrNull()?.mediaMetadata?.extras?.getString(EXTRA_ORIGEN) ?: origen
                    val items = mediaItems.mapNotNull { m ->
                        trackId(m.mediaId)?.let { m.buildUpon().setUri(api.urlAudio(it)).build() }
                    }
                    // Desde la voz o el sistema el indice puede venir sin definir
                    val desde = if (startIndex == C.INDEX_UNSET) 0 else startIndex
                    MediaSession.MediaItemsWithStartPosition(items, desde.coerceIn(0, (items.size - 1).coerceAtLeast(0)), inicio)
                }
            }
        }

        /** La lupa de Android Auto: playlists y canciones que coinciden. */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val encontrados = runCatching { buscarCatalogo(query) }.getOrDefault(emptyList())
            busquedas[query] = encontrados
            session.notifySearchResultChanged(browser, query, encontrados.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val todos = busquedas[query] ?: runCatching { buscarCatalogo(query) }.getOrDefault(emptyList())
            val desde = (page * pageSize).coerceAtMost(todos.size)
            val hasta = (desde + pageSize).coerceAtMost(todos.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(todos.subList(desde, hasta)), params)
        }

        /** Al subir al coche (o pulsar play en los auriculares) sin que la app
         *  este abierta: sigue con la cola guardada. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            colaGuardada() ?: throw UnsupportedOperationException("No hay nada guardado")
        }
    }

    companion object {
        const val RAIZ = "raiz"
        const val COLA = "cola"
        const val PLAYLISTS = "playlists"
        const val EXTRA_ORIGEN = "origen"
        const val ACCION_ALEATORIO = "es.enguillem.djlibrary.ALEATORIO"

        /** El id de la cancion en cualquiera de los ids del catalogo:
         *  "t:12", "p:3:12", "c:0:12". */
        fun trackId(mediaId: String): Int? = mediaId.substringAfterLast(':').toIntOrNull()

        fun extrasOrigen(origen: String) = Bundle().apply { putString(EXTRA_ORIGEN, origen) }
    }
}
